// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.dex;
import java.io.*;
import java.util.*;

/** Single owner, single process, app-private root. No IPC or lease management yet. */
public final class ApkSnapshotStore {
 private final File root;
 private final long quota;
 public ApkSnapshotStore(File privateRoot,long quota)throws IOException{
  if(quota<1)throw new IllegalArgumentException("quota");
  root=privateRoot.getCanonicalFile();this.quota=quota;
  if(!root.isDirectory()&&!root.mkdirs())throw new IOException("root");
 }
 public static final class Input {
  public final String name;public final InputStream stream;
  public Input(String name,InputStream stream){this.name=name;this.stream=Objects.requireNonNull(stream);}
 }
 private static long usage(File f,long remaining)throws IOException{
  if(f.isDirectory()){
   File[] children=f.listFiles();if(children==null)throw new IOException("list");
   long sum=0;for(File child:children){long n=usage(child,remaining-sum);if(n>remaining-sum)throw new IOException("quota");sum+=n;}return sum;
  }
  long n=f.length();if(n>remaining)throw new IOException("quota");return n;
 }
 private static void remove(File f)throws IOException{
  if(f.isDirectory()){File[] children=f.listFiles();if(children==null)throw new IOException("list");for(File c:children)remove(c);}
  if(f.exists()&&!f.delete())throw new IOException("cleanup");
 }
 private static void verify(File dir,ApkProjectIdentity id)throws IOException{
  File[] files=dir.listFiles();if(files==null||files.length!=id.artifacts.size()+1)throw new IOException("snapshot inventory");
  if(!readManifest(dir).digest.equals(id.digest))throw new IOException("manifest identity");
  for(ApkProjectIdentity.Artifact a:id.artifacts){
   try(InputStream in=new FileInputStream(new File(dir,a.name))){
    ApkProjectIdentity.Artifact actual=ApkProjectIdentity.measure(a.name,in,a.size);
    if(actual.size!=a.size||!actual.sha256.equals(a.sha256))throw new IOException("snapshot integrity");
   }
  }
 }
 public synchronized ApkProjectIdentity publish(List<Input> inputs)throws IOException{
  if(inputs==null||inputs.isEmpty()||inputs.size()>256)throw new IOException("artifact count");
  List<Input> copy=new ArrayList<>(inputs);
  Set<String> names=new HashSet<>();
  for(Input i:copy)if(i.name==null||!i.name.matches("[A-Za-z0-9_.-]{1,508}\\.apk")||!names.add(i.name))throw new IOException("artifact name");
  if(!copy.get(0).name.equals("base.apk"))throw new IOException("base first");
  long remaining=quota-usage(root,quota);
  File staging=new File(root,"stage-"+UUID.randomUUID());
  if(!staging.mkdir())throw new IOException("staging");
  try{
   List<ApkProjectIdentity.Artifact> artifacts=new ArrayList<>();
   for(Input i:copy){
    File f=new File(staging,i.name);
    try(FileOutputStream out=new FileOutputStream(f)){
     byte[] buf=new byte[16384];int n;
     while((n=i.stream.read(buf))!=-1){
      if(n==0||n>remaining)throw new IOException("quota or stalled input");
      out.write(buf,0,n);remaining-=n;
     }out.getFD().sync();
    }
    try(InputStream in=new FileInputStream(f)){artifacts.add(ApkProjectIdentity.measure(i.name,in,f.length()));}
   }
   ApkProjectIdentity id=new ApkProjectIdentity(artifacts);
   writeManifest(staging,id);
   usage(root,quota);
   verify(staging,id);
   File target=new File(root,id.digest);
   if(target.exists())verify(target,id);
   else if(!staging.renameTo(target))throw new IOException("publish");
   return id;
  }finally{if(staging.exists())remove(staging);}
 }
 private static void writeManifest(File dir,ApkProjectIdentity id)throws IOException{
  try(FileOutputStream file=new FileOutputStream(new File(dir,"manifest.bin"));DataOutputStream out=new DataOutputStream(file)){
   out.writeUTF("apk-project-v1");out.writeInt(id.artifacts.size());
   for(ApkProjectIdentity.Artifact a:id.artifacts){out.writeUTF(a.name);out.writeUTF(a.sha256);out.writeLong(a.size);}
   out.flush();file.getFD().sync();
  }
 }
 private static ApkProjectIdentity readManifest(File dir)throws IOException{
  File manifest=new File(dir,"manifest.bin");
  if(manifest.length()>200000)throw new IOException("manifest limit");
  try(DataInputStream in=new DataInputStream(new FileInputStream(manifest))){
   if(!"apk-project-v1".equals(in.readUTF()))throw new IOException("manifest version");
   int n=in.readInt();if(n<1||n>256)throw new IOException("manifest count");
   List<ApkProjectIdentity.Artifact> a=new ArrayList<>();
   for(int i=0;i<n;i++){
    String name=in.readUTF();
    if(!name.matches("[A-Za-z0-9_.-]{1,508}\\.apk"))throw new IOException("manifest name");
    a.add(new ApkProjectIdentity.Artifact(name,in.readUTF(),in.readLong()));
   }
   if(in.read()!=-1)throw new IOException("manifest trailing bytes");
   return new ApkProjectIdentity(a);
  }catch(IllegalArgumentException e){throw new IOException("manifest invalid",e);}
 }
 public synchronized ApkProjectIdentity reopen(String digest)throws IOException{
  if(digest==null||!digest.matches("[0-9a-f]{64}"))throw new IOException("project digest");
  File dir=new File(root,digest);ApkProjectIdentity id=readManifest(dir);
  if(!digest.equals(id.digest))throw new IOException("project mismatch");
  verify(dir,id);return id;
 }
 public synchronized void verify(ApkProjectIdentity id)throws IOException{verify(new File(root,id.digest),id);}
 /** Caller must own the store exclusively and have no active imports. */
 public synchronized void cleanupStaging()throws IOException{
  File[] files=root.listFiles();if(files==null)throw new IOException("list");
  for(File f:files)if(f.getName().matches("stage-[0-9a-f-]{36}"))remove(f);
 }
}
