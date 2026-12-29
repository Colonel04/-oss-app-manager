package io.github.muntashirakon.AppManager.dex;

import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import java.io.BufferedInputStream;
import java.io.InputStream;
import org.junit.Test;
import static org.junit.Assert.*;
import io.github.muntashirakon.AppManager.backup.convert.OABConverter;

public class CanonicalDexFixtureTest {
    @Test public void actualDexInstructionOffsets() throws Exception {
        String path=OABConverter.PATH_SUFFIX+"/ademar.textlauncher/classes.dex";
        try(InputStream raw=getClass().getClassLoader().getResourceAsStream(path)) {
            assertNotNull(path,raw);
            DexBackedDexFile dex=DexBackedDexFile.fromInputStream(Opcodes.forApi(28),new BufferedInputStream(raw));
            int count=0;
            for(ClassDef cls:dex.getClasses()) for(Method m:cls.getMethods()) {
                if(m.getImplementation()==null) continue;
                int offset=0;
                for(Instruction ins:m.getImplementation().getInstructions()) {
                    assertNotNull(ins.getOpcode());
                    assertTrue(ins.getCodeUnits()>0);
                    int next=Math.addExact(offset,ins.getCodeUnits());
                    assertTrue(next>offset);
                    offset=next;
                    count++;
                }
            }
            assertTrue(count>0);
        }
    }
}
