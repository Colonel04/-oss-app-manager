// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.dex;

import java.io.*;
import java.security.*;
import java.util.*;
import java.nio.charset.StandardCharsets;

/** Content identity only; does not grant access or establish snapshot ownership. */
public final class ApkProjectIdentity {
    public static final class Artifact {
        public final String name, sha256;
        public final long size;
        public Artifact(String name,String sha256,long size) {
            if(name==null||name.isEmpty()||name.length()>512||name.indexOf('/')>=0||name.indexOf('\\')>=0||name.indexOf(0)>=0||sha256==null||!sha256.matches("[0-9a-f]{64}")||size<0)
                throw new IllegalArgumentException("Invalid artifact");
            this.name=name;this.sha256=sha256;this.size=size;
        }
    }
    public final List<Artifact> artifacts;
    public final String digest;
    public ApkProjectIdentity(List<Artifact> input) {
        if(input==null||input.isEmpty()||input.size()>256)throw new IllegalArgumentException("Artifact count");
        List<Artifact> copy=new ArrayList<>(input);
        Set<String> names=new HashSet<>();
        for(Artifact a:copy)if(!names.add(a.name))throw new IllegalArgumentException("Duplicate artifact");
        if(!copy.get(0).name.equals("base.apk"))throw new IllegalArgumentException("Base must be first");
        artifacts=Collections.unmodifiableList(copy);
        try {
            ByteArrayOutputStream bytes=new ByteArrayOutputStream();
            DataOutputStream out=new DataOutputStream(bytes);
            out.writeUTF("apk-project-v1");out.writeInt(copy.size());
            for(Artifact a:copy){out.writeUTF(a.name);out.writeUTF(a.sha256);out.writeLong(a.size);}
            out.flush();digest=hex(hash().digest(bytes.toByteArray()));
        }catch(IOException e){throw new AssertionError(e);}
    }
    private static MessageDigest hash(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    private static String hex(byte[] bytes){StringBuilder b=new StringBuilder();for(byte v:bytes){b.append(Character.forDigit((v>>>4)&15,16));b.append(Character.forDigit(v&15,16));}return b.toString();}
    public static Artifact measure(String name,InputStream in,long limit)throws IOException {
        if(limit<0)throw new IllegalArgumentException("Limit");
        MessageDigest d=hash();long size=0;byte[] buf=new byte[16384];int n;
        while((n=in.read(buf))!=-1){if(n==0||n>limit-size)throw new IOException("Artifact limit or stalled input");d.update(buf,0,n);size+=n;}
        return new Artifact(name,hex(d.digest()),size);
    }
}
