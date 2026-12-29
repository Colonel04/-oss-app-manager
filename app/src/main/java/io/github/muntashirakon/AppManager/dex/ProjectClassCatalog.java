// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.dex;

import java.util.*;
import java.io.IOException;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.MultiDexContainer;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;

/** Bounded metadata catalog. Does not retain DEX objects or resolve class loaders. */
public final class ProjectClassCatalog {
 public static final class Entry {
  public final String artifact,dex,descriptor;
  Entry(String a,String d,String c){artifact=a;dex=d;descriptor=c;}
 }
 private final Map<String,List<Entry>> index;
 private final List<Entry> entries;
 private ProjectClassCatalog(List<Entry> all){
  entries=Collections.unmodifiableList(new ArrayList<>(all));
  Map<String,List<Entry>> m=new HashMap<>();
  for(Entry e:all)m.computeIfAbsent(e.descriptor,k->new ArrayList<>()).add(e);
  for(Map.Entry<String,List<Entry>> e:m.entrySet())e.setValue(Collections.unmodifiableList(e.getValue()));
  index=Collections.unmodifiableMap(m);
 }
 public List<Entry> candidates(String descriptor){List<Entry> e=index.get(descriptor);return e==null?Collections.emptyList():e;}
 public int size(){return entries.size();}
 public List<Entry> page(int offset,int count){
  if(offset<0||offset>size()||count<1||count>500)throw new IllegalArgumentException("Page");
  return entries.subList(offset,offset+Math.min(count,size()-offset));
 }
 public static final class Builder {
  private final int limit;
  private final List<Entry> entries=new ArrayList<>();
  private final Set<String> keys=new HashSet<>();
  public Builder(int limit){if(limit<1)throw new IllegalArgumentException();this.limit=limit;}
  public void add(String artifact,String dex,String descriptor)throws IOException{
   if(artifact==null||dex==null||descriptor==null||artifact.isEmpty()||dex.isEmpty()||!descriptor.startsWith("L")||!descriptor.endsWith(";")||artifact.length()>512||dex.length()>512||descriptor.length()>4096||artifact.indexOf(0)>=0||dex.indexOf(0)>=0||descriptor.indexOf(0)>=0)throw new IOException("Invalid class identity");
   String key=artifact+"\u0000"+dex+"\u0000"+descriptor;
   if(entries.size()>=limit||!keys.add(key))throw new IOException("Catalog limit or duplicate exact identity");
   entries.add(new Entry(artifact,dex,descriptor));
  }
  public ProjectClassCatalog build(){List<Entry> sorted=new ArrayList<>(entries);sorted.sort(Comparator.comparing((Entry e)->e.artifact).thenComparing(e->e.dex).thenComparing(e->e.descriptor));return new ProjectClassCatalog(sorted);}
 }
 public static ProjectClassCatalog read(String artifact,MultiDexContainer<? extends DexBackedDexFile> container,int limit)throws IOException{
  Builder b=new Builder(limit);
  for(String name:container.getDexEntryNames()){
   MultiDexContainer.DexEntry<? extends DexBackedDexFile> e=container.getEntry(name);
   if(e==null)throw new IOException("Missing DEX");
   DexBackedDexFile dex=e.getDexFile();
   if(dex.supportsOptimizedOpcodes())throw new IOException("Unsupported optimized DEX");
   for(ClassDef c:dex.getClasses())b.add(artifact,name,c.getType());
  }
  return b.build();
 }
}
