package io.github.muntashirakon.AppManager.dex;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.io.*;
import java.util.*;
public class ApkSnapshotStoreTest {
 @Rule public TemporaryFolder temp=new TemporaryFolder();
 private static List<ApkSnapshotStore.Input> input(byte... bytes){return Collections.singletonList(new ApkSnapshotStore.Input("base.apk",new ByteArrayInputStream(bytes)));}
 @Test public void publishVerifyAndDetectCorruption()throws Exception{
  File root=temp.newFolder();ApkSnapshotStore s=new ApkSnapshotStore(root,4096,d->{});
  ApkProjectIdentity id=s.publish(input((byte)1,(byte)2));s.verify(id);
  assertEquals(id.digest,new ApkSnapshotStore(root,4096,d->{}).reopen(id.digest).digest);
  assertEquals(id.digest,s.publish(input((byte)1,(byte)2)).digest);
  assertEquals(1,root.list().length);
  try(FileOutputStream out=new FileOutputStream(new File(new File(root,id.digest),"base.apk"))){out.write(3);}
  try{s.verify(id);fail();}catch(IOException expected){}
 }
 @Test public void failedImportPublishesNothing()throws Exception{
  File root=temp.newFolder();ApkSnapshotStore s=new ApkSnapshotStore(root,1,d->{});
  try{s.publish(input((byte)1,(byte)2));fail();}catch(IOException expected){}
  assertEquals(0,root.list().length);
  try{s.publish(Collections.singletonList(new ApkSnapshotStore.Input("../base.apk",new ByteArrayInputStream(new byte[0]))));fail();}catch(IOException expected){}
  assertEquals(0,root.list().length);
 }
 @Test public void cleanupAbandonedStaging()throws Exception{
  File root=temp.newFolder();ApkSnapshotStore s=new ApkSnapshotStore(root,4096,d->{});
  File abandoned=new File(root,"stage-"+UUID.randomUUID());assertTrue(abandoned.mkdir());
  ApkProjectIdentity id=s.publish(input((byte)1));s.cleanupStaging();assertFalse(abandoned.exists());s.verify(id);
 }
 @Test public void directorySyncFailureDoesNotPublish()throws Exception{
  for(int failAt:new int[]{3,4}){
   File root=temp.newFolder();int[] calls={0};
   ApkSnapshotStore s=new ApkSnapshotStore(root,4096,d->{if(++calls[0]==failAt)throw new IOException("injected");});
   try{s.publish(input((byte)1));fail();}catch(IOException expected){}
   assertEquals(0,root.list().length);
  }
 }
 @Test public void repeatedSyncFailurePoisonsStore()throws Exception{
  File root=temp.newFolder();int[] calls={0};
  ApkSnapshotStore s=new ApkSnapshotStore(root,4096,d->{if(++calls[0]>=4)throw new IOException("injected persistent failure");});
  try{s.publish(input((byte)1));fail();}catch(IOException expected){assertTrue(expected.getSuppressed().length>0);}
  try{s.publish(input((byte)2));fail();}catch(IOException expected){assertTrue(expected.getMessage().contains("recovery"));}
 }
}
