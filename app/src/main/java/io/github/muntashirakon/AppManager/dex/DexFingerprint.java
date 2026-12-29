// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.dex;
import java.io.*;
import java.util.zip.*;
/** Fingerprints uncompressed DEX bytes; entry identity remains distinct from content hash. */
public final class DexFingerprint {
 public final String artifact,entry,sha256;
 public final long size;
 private DexFingerprint(String artifact,String entry,ApkProjectIdentity.Artifact bytes){
  this.artifact=artifact;this.entry=entry;sha256=bytes.sha256;size=bytes.size;
 }
 public static DexFingerprint measure(String artifact,ZipFile zip,String entry,long limit)throws IOException{
  if(artifact==null||artifact.isEmpty()||entry==null||!entry.matches("classes([2-9]|[1-9][0-9]+)?\\.dex"))throw new IOException("Unsupported DEX entry");
  ZipEntry found=null;
  java.util.Enumeration<? extends ZipEntry> all=zip.entries();
  while(all.hasMoreElements()){ZipEntry e=all.nextElement();if(entry.equals(e.getName())){if(found!=null)throw new IOException("Duplicate ZIP entry");found=e;}}
  if(found==null||found.isDirectory())throw new IOException("Missing DEX");
  try(InputStream in=zip.getInputStream(found)){
   return new DexFingerprint(artifact,entry,ApkProjectIdentity.measure(entry,in,limit));
  }
 }
}
