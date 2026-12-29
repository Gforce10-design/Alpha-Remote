package kr.local.alpharemote;

import android.app.Instrumentation;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import java.io.File;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.util.Arrays;

/** Test-only, on a clean emulator profile. Never log the random input, verifier or encrypted record. */
final class HostPasswordFixture {
    private static final SecureRandom random=new SecureRandom();
    private static byte[] fresh() {
        byte[] scratch=new byte[32];
        random.nextBytes(scratch);
        for (int i=0;i<scratch.length;i++) scratch[i]=(byte)(33+(scratch[i]&0xff)%90);
        byte[] record=ShareEngine.verifier(scratch);
        if (!Arrays.equals(scratch,new byte[scratch.length])) throw new AssertionError("raw input retained");
        if (record==null || record.length<32 || record.length>=128) throw new AssertionError("verifier generation");
        return record;
    }
    static String run(Instrumentation test,String action) throws Exception {
        if (!Build.HARDWARE.equals("ranchu") || !"off".equals(ShareEngine.phase()) || ScreenShareService.running)
            throw new AssertionError("clean emulator required");
        var context=test.getTargetContext();
        var marker=new File(context.getNoBackupFilesDir(),"fixture-created");
        var stored=new File(context.getNoBackupFilesDir(),"host-password-v1.bin");
        var store=new HostPasswordStore(context);
        switch(action) {
        case "save" -> {
            if (store.configured() || marker.exists()) throw new AssertionError("unrelated setting present");
            byte[] value=fresh();
            try {
                store.save(value);
                byte[] disk=Files.readAllBytes(stored.toPath());
                byte[] opened=store.load();
                try {
                    if (!Arrays.equals(opened,value) || Arrays.equals(disk,value) || disk.length<=value.length)
                        throw new AssertionError("protected storage");
                } finally {HostPasswordEditor.wipe(disk);HostPasswordEditor.wipe(opened);}
                if (!marker.createNewFile()) throw new AssertionError("test setup");
            } finally {HostPasswordEditor.wipe(value);}
        }
        case "reopen" -> {
            if (!marker.isFile() || !store.configured()) throw new AssertionError("setting lost after process close");
            byte[] original=store.load();
            if (original.length<32) throw new AssertionError("missing record");
            byte[] copy=original.clone();
            if (ShareEngine.beginVerified(copy,1280,800,true) || !"off".equals(ShareEngine.phase()) ||
                    !Arrays.equals(copy,new byte[copy.length])) throw new AssertionError("unapproved sharing or uncleared record");
            var launch=new Intent(context,ShareActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            var activity=(ShareActivity)test.startActivitySync(launch);
            try {
                test.waitForIdleSync();
                test.runOnMainSync(()->{
                    Button change=activity.findViewById(R.id.fixedManage);
                    if (!activity.getString(R.string.fixed_change).contentEquals(change.getText()) ||
                        activity.findViewById(R.id.sharePass).getVisibility()==View.VISIBLE ||
                        (activity.getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_SECURE)==0)
                        throw new AssertionError("fixed setting not reflected in protected form");
                });
            } finally {test.runOnMainSync(activity::finish);}
            byte[] changed=fresh();
            try {
                store.save(changed);
                byte[] reopened=store.load();
                try {if (!Arrays.equals(reopened,changed)||Arrays.equals(reopened,original))
                    throw new AssertionError("replacement was not atomic");}
                finally {HostPasswordEditor.wipe(reopened);}
                Files.write(stored.toPath(),new byte[4]);
                boolean refused=false;
                try {store.load();}catch (Exception invalid) {refused=true;}
                if (!refused) throw new AssertionError("corruption accepted");
                store.forget();
                if (store.configured())throw new AssertionError("delete failed");
                if (!marker.delete())throw new AssertionError("fixture cleanup");
            } finally {HostPasswordEditor.wipe(changed);HostPasswordEditor.wipe(original);}
        }
        default -> throw new AssertionError("unknown test");
        }
        return "PASS - host password "+action+" with Android Keystore, no screen sharing";
    }
}
