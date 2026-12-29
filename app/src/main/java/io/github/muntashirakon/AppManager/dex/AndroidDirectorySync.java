// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.muntashirakon.AppManager.dex;
import android.system.Os;
import android.system.OsConstants;
import android.system.ErrnoException;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
final class AndroidDirectorySync {
 private AndroidDirectorySync(){}
 static void sync(File directory)throws IOException{
  try{
   FileDescriptor fd=Os.open(directory.getAbsolutePath(),OsConstants.O_RDONLY|OsConstants.O_CLOEXEC,0);
   try{if(!OsConstants.S_ISDIR(Os.fstat(fd).st_mode))throw new IOException("Not a directory");Os.fsync(fd);}finally{Os.close(fd);}
  }catch(ErrnoException e){throw new IOException("Directory sync failed",e);}
 }
}
