package cn.lanpad.touch;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.ParcelFileDescriptor;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** One-way bootstrap pipe for the authorized ADB shell. No filesystem or saved-key access. */
public final class UsbEnrollment extends ContentProvider {
    static volatile PadServer available;
    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        // Check the caller as well as the manifest permission. Only Android's shell
        // UID can use the pipe, even if another app was granted DUMP for debugging.
        if (Binder.getCallingUid() != 2000 || !"r".equals(mode) ||
                !"content://cn.lanpad.touch.usb/enroll".equals(uri.toString()))
            throw new SecurityException("ADB setup only");
        PadServer target = available;
        if (target == null) throw new FileNotFoundException("Not waiting for first pairing");
        try {
            byte[] line = (target.invite() + "\n").getBytes(StandardCharsets.US_ASCII);
            ParcelFileDescriptor[] ends = ParcelFileDescriptor.createPipe();
            try (OutputStream stream = new ParcelFileDescriptor.AutoCloseOutputStream(ends[1])) {
                stream.write(line);
            }
            return ends[0];
        } catch (IOException e) {
            throw new FileNotFoundException("Not available");
        }
    }
    @Override public String getType(Uri u) { return null; }
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o) { return null; }
    @Override public Uri insert(Uri u,ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u,String s,String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u,ContentValues v,String s,String[] a) { throw new UnsupportedOperationException(); }
}
