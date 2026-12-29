package kr.local.alpharemote;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileOutputStream;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Local host verifier only. No passwords, viewer tokens or backups. Call on the share worker. */
final class HostPasswordStore {
    private static final String ALIAS="kr.local.alpharemote.host.v1";
    private static final String PROVIDER="AndroidKeyStore";
    private static final String CIPHER="AES/GCM/NoPadding";
    private static final int NONCE=12;
    private final AtomicFile file;

    HostPasswordStore(Context app) {
        file=new AtomicFile(new File(app.getNoBackupFilesDir(),"host-password-v1.bin"));
    }
    boolean configured() {
        File current=file.getBaseFile();
        return current.isFile() || new File(current.getPath()+".bak").isFile();
    }
    private static KeyStore keys() throws Exception {
        KeyStore keys=KeyStore.getInstance(PROVIDER);
        keys.load(null);
        return keys;
    }
    private static SecretKey key(boolean create) throws Exception {
        KeyStore store=keys();
        if (store.containsAlias(ALIAS)) return (SecretKey)store.getKey(ALIAS,null);
        if (!create) throw new GeneralSecurityException();
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,PROVIDER);
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setUnlockedDeviceRequired(true).build());
        return generator.generateKey();
    }
    void save(byte[] verifier) throws Exception {
        if (verifier==null || verifier.length<32 || verifier.length>=128) throw new GeneralSecurityException();
        Cipher cipher=Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] iv=cipher.getIV();
        if (iv==null || iv.length!=NONCE) throw new GeneralSecurityException();
        byte[] sealed=cipher.doFinal(verifier);
        FileOutputStream out=null;
        try {
            out=file.startWrite();
            out.write(iv);
            out.write(sealed);
            file.finishWrite(out);
        } catch (Exception failure) {
            if (out!=null) file.failWrite(out);
            throw failure;
        } finally {Arrays.fill(sealed,(byte)0);}
    }
    byte[] load() throws Exception {
        byte[] sealed=file.readFully();
        try {
            if (sealed.length<NONCE+16+32 || sealed.length>=NONCE+16+128) throw new GeneralSecurityException();
            Cipher c=Cipher.getInstance(CIPHER);
            c.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,sealed,0,NONCE));
            return c.doFinal(sealed,NONCE,sealed.length-NONCE);
        } finally {Arrays.fill(sealed,(byte)0);}
    }
    void forget() throws Exception {
        KeyStore k=keys();
        if (k.containsAlias(ALIAS)) k.deleteEntry(ALIAS);
        file.delete();
        if (configured()) throw new GeneralSecurityException();
    }
}
