package io.github.muntashirakon.AppManager.dex;
import org.junit.Test;
import static org.junit.Assert.*;
import java.io.*;
import java.util.zip.*;
import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import io.github.muntashirakon.AppManager.backup.convert.OABConverter;
public class MultiDexCollisionTest {
 @Test public void realDuplicateDefinitions()throws Exception{
  File apk=File.createTempFile("collision",".apk");
  try{
   try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(apk))){
    for(String name:new String[]{"classes.dex","classes2.dex"}){
     out.putNextEntry(new ZipEntry(name));
     try(InputStream in=getClass().getClassLoader().getResourceAsStream(OABConverter.PATH_SUFFIX+"/ademar.textlauncher/classes.dex")){
      assertNotNull(in);byte[] buf=new byte[8192];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);
     }out.closeEntry();
    }
   }
   ProjectClassCatalog c=ProjectClassCatalog.read("base.apk",DexFileFactory.loadDexContainer(apk,Opcodes.forApi(28)),100000);
   assertTrue(c.size()>0);
   for(int i=0;i<c.size();i++){
    ProjectClassCatalog.Entry e=c.page(i,1).get(0);
    assertEquals(2,c.candidates(e.descriptor).size());
    assertNotEquals(c.candidates(e.descriptor).get(0).dex,c.candidates(e.descriptor).get(1).dex);
   }
   File privateRoot=java.nio.file.Files.createTempDirectory("snapshot-test").toFile();
   try{
    ApkSnapshotStore store=new ApkSnapshotStore(privateRoot,20000000,d->{});
    ApkProjectIdentity id;
    try(InputStream in=new FileInputStream(apk)){
     id=store.publish(java.util.Collections.singletonList(new ApkSnapshotStore.Input("base.apk",in)));
    }
    ApkSnapshotStore.Catalog bound=store.catalog(id.digest,28,100000,2,20000000);
    assertEquals(id.digest,bound.project.digest);
    assertEquals(c.size(),bound.classes.size());
    assertEquals(2,bound.dexFiles.size());
    try{store.catalog(id.digest,28,100000,1,20000000);fail();}catch(IOException expected){}
    try{store.catalog(id.digest,28,100000,2,1);fail();}catch(IOException expected){}
    try{store.catalog(id.digest,28,1,2,20000000);fail();}catch(IOException expected){}
   }finally{
    try(java.util.stream.Stream<java.nio.file.Path> paths=java.nio.file.Files.walk(privateRoot.toPath())){
     for(java.nio.file.Path p:(Iterable<java.nio.file.Path>)paths.sorted(java.util.Comparator.reverseOrder())::iterator)java.nio.file.Files.delete(p);
    }
   }
   try(ZipFile zip=new ZipFile(apk)){
    DexFingerprint a=DexFingerprint.measure("base.apk",zip,"classes.dex",10000000);
    DexFingerprint b=DexFingerprint.measure("base.apk",zip,"classes2.dex",10000000);
    assertEquals(a.sha256,b.sha256);assertNotEquals(a.entry,b.entry);
   }
  }finally{assertTrue(apk.delete());}
 }
}
