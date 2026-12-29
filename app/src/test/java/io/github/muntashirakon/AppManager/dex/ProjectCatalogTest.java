package io.github.muntashirakon.AppManager.dex;
import org.junit.Test;
import static org.junit.Assert.*;
import java.util.*;
import java.io.*;
public class ProjectCatalogTest {
 @Test public void identityAndOrder()throws Exception{
  ApkProjectIdentity.Artifact a=ApkProjectIdentity.measure("base.apk",new ByteArrayInputStream(new byte[]{1}),1);
  ApkProjectIdentity.Artifact b=ApkProjectIdentity.measure("split.apk",new ByteArrayInputStream(new byte[]{2}),1);
  List<ApkProjectIdentity.Artifact> list=new ArrayList<>(Arrays.asList(a,b));
  ApkProjectIdentity p=new ApkProjectIdentity(list);
  assertEquals(p.digest,new ApkProjectIdentity(list).digest);
  list.clear();assertEquals(2,p.artifacts.size());
  assertNotEquals(p.digest,new ApkProjectIdentity(Collections.singletonList(a)).digest);
  try{ApkProjectIdentity.measure("base.apk",new ByteArrayInputStream(new byte[]{1,2}),1);fail();}catch(IOException expected){}
 }
 @Test public void duplicatePreservation()throws Exception{
  ProjectClassCatalog.Builder b=new ProjectClassCatalog.Builder(3);
  b.add("base.apk","classes2.dex","LA;");
  b.add("base.apk","classes.dex","LA;");
  b.add("split.apk","classes.dex","LA;");
  ProjectClassCatalog c=b.build();
  assertEquals(3,c.candidates("LA;").size());
  assertEquals("classes.dex",c.page(0,1).get(0).dex);
  assertTrue(c.candidates("LB;").isEmpty());
  try{b.add("base.apk","classes.dex","LB;");fail();}catch(IOException expected){}
  assertEquals(3,c.size());
 }
}
