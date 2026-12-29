package kr.local.alpharemote;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.text.InputFilter;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import java.net.URI;
import java.util.Locale;

/** A public model label is separate from the private HTTPS identity. */
final class DeviceLabels {
    private static final String KEY = "local_display_name";
    private DeviceLabels() {}

    static String clean(String s) {
        if (s == null) return "";
        String value = s.replaceAll("[\\p{Cntrl}\\p{Cf}\\p{Z}\\s]+", " ").trim();
        int count = value.codePointCount(0, value.length());
        return count <= 48 ? value : value.substring(0, value.offsetByCodePoints(0, 48)).trim();
    }

    static String model(String model) {
        String label = clean(model);
        String code = label.toUpperCase(Locale.ROOT);
        if (code.matches("SM-S938[A-Z0-9]*(/DS)?")) return "Galaxy S25 Ultra";
        if (code.matches("SM-X82[06][A-Z0-9]*")) return "Galaxy Tab S10+";
        return label;
    }

    // Do not use the current activity size: a phone can be running in a very
    // large DeX window and a tablet can be showing a small split-screen view.
    @SuppressWarnings("deprecation")
    static boolean tablet(Context context) {
        String model = model(Build.MODEL);
        if ("Galaxy S25 Ultra".equals(model)) return false;
        if ("Galaxy Tab S10+".equals(model)) return true;
        Display d = context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (d == null) return context.getResources().getConfiguration().smallestScreenWidthDp >= 600;
        DisplayMetrics m = new DisplayMetrics();
        d.getRealMetrics(m);
        return Math.min(m.widthPixels, m.heightPixels) / Math.max(0.5f, m.density) >= 600;
    }

    static String role(Context context) { return tablet(context) ? "이 태블릿" : "이 폰"; }
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("device_labels", Context.MODE_PRIVATE);
    }

    static String local(Context context) {
        String custom = clean(prefs(context).getString(KEY, ""));
        if (!custom.isEmpty()) return custom;
        String model = model(Build.MODEL);
        return model.isEmpty() ? (tablet(context) ? "Android 태블릿" : "Android 폰") : model;
    }

    static String shortHost(URI address) {
        String host = address.getHost();
        return host == null ? "" : host.split("\\.")[0];
    }

    static String remoteKind(String platform, String type) {
        return switch (platform) {
            case "macos" -> "Mac";
            case "windows" -> "Windows PC";
            case "linux" -> "Linux PC";
            case "android" -> switch (type) {
                case "tablet" -> "Android 태블릿";
                case "phone" -> "Android 폰";
                default -> "Android 기기";
            };
            case "ios" -> "tablet".equals(type) ? "iPad" : "phone".equals(type) ? "iPhone" : "iPhone·iPad";
            default -> "기기";
        };
    }

    static DeviceGroups.Place place(Context context,String id) {
        try { return DeviceGroups.Place.valueOf(prefs(context).getString("group:"+id,"AUTO")); }
        catch (IllegalArgumentException e) { return DeviceGroups.Place.AUTO; }
    }
    static void restore(Context context,String id) {
        prefs(context).edit().remove("group:"+id).apply();
    }
    private static String aliasKey(HostDiscovery.Computer device) {
        return device.address()==null ? "aliasId:"+device.id() : "alias:"+device.address();
    }
    static String destination(Context context, DeviceGroups.Item item) {
        String local = clean(prefs(context).getString(aliasKey(item.primary()), ""));
        return local.isEmpty() ? destination(context,item.route()) : local;
    }
    static String destination(Context context, HostDiscovery.Computer device) {
        if (device.address() == null) return clean(device.name());
        String alias = clean(prefs(context).getString("alias:" + device.address(), ""));
        if (!alias.isEmpty()) return alias;
        String name = clean(device.name());
        if (name.isEmpty() || name.equals("Android · " + shortHost(device.address()))
                || name.equals("iPhone / iPad · " + shortHost(device.address()))) {
            return remoteKind(device.platform(),device.deviceType());
        }
        return name;
    }

    static boolean favorite(Context context, HostDiscovery.Computer d) {
        return prefs(context).getBoolean("star:"+d.id(),false);
    }
    static void opened(Context context,String id) {
        prefs(context).edit().putLong("recent:"+id,System.currentTimeMillis()).apply();
    }
    static void prioritizeGroups(Context context,java.util.List<DeviceGroups.Item> devices) {
        SharedPreferences stored=prefs(context);
        devices.sort((a,b) -> DeviceAvailability.compare(a.route().rank(),stored.getBoolean("star:"+a.primary().id(),false),
            stored.getLong("recent:"+a.primary().id(),0),b.route().rank(),stored.getBoolean("star:"+b.primary().id(),false),
            stored.getLong("recent:"+b.primary().id(),0)));
    }

    static void rename(Context context, HostDiscovery.Computer device, Runnable changed) {
        edit(context, device, device, changed);
    }
    static void edit(Context context, HostDiscovery.Computer device, HostDiscovery.Computer route, Runnable changed) {
        boolean local = device == null;
        String key = local ? KEY : aliasKey(device);
        SharedPreferences preferences = prefs(context);
        String value = preferences.getString(key, "");
        int pad = Math.round(22 * context.getResources().getDisplayMetrics().density);
        LinearLayout group = new LinearLayout(context);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setPadding(pad,pad/2,pad,0);
        TextView note = new TextView(context);
        note.setText(local ? "화면을 공유할 때 같은 계정의 기기에 표시할 이름입니다. Tailscale 주소는 그대로 유지됩니다."
            : (device.address()==null ? device.name() : device.address().getRawAuthority())
              + (route==device ? "" : "\n공유 주소  " + route.address().getRawAuthority())
              + "\n이 화면에서만 적용되며 Tailscale 등록은 유지됩니다.");
        note.setTextColor(0xffbdcde2);
        note.setTextSize(14);
        group.addView(note);
        EditText entry = new EditText(context);
        entry.setSingleLine(true);
        entry.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        entry.setImeOptions(EditorInfo.IME_ACTION_DONE);
        entry.setFilters(new InputFilter[]{new InputFilter.LengthFilter(40)});
        entry.setText(value);
        entry.setHint(local ? model(Build.MODEL) : device.name());
        entry.setSelectAllOnFocus(true);
        group.addView(entry);
        CheckBox pin = new CheckBox(context);
        RadioGroup placement = new RadioGroup(context);
        if (!local) {
            pin.setText(R.string.favorite);
            pin.setChecked(favorite(context,device));
            group.addView(pin);
            String[] titles={"자동 분류", "내 기기에 표시", "앱 및 서비스로 이동", "기기 숨기기"};
            for (DeviceGroups.Place choice: DeviceGroups.Place.values()) {
                RadioButton radio=new RadioButton(context);
                radio.setId(View.generateViewId());
                radio.setText(titles[choice.ordinal()]);
                radio.setTag(choice);
                radio.setMinHeight(Math.round(48*context.getResources().getDisplayMetrics().density));
                placement.addView(radio);
                if (choice==place(context,device.id())) placement.check(radio.getId());
            }
            group.addView(placement);
        }
        ScrollView scroll=new ScrollView(context);
        scroll.addView(group);
        new AlertDialog.Builder(context).setTitle(local ? "이 기기의 표시 이름" : "기기 정보와 별칭")
            .setView(scroll).setNegativeButton(R.string.cancel,null)
            .setNeutralButton("기본 이름", (dialog, which) -> {
                preferences.edit().remove(key).apply();
                changed.run();
            })
            .setPositiveButton("저장",(dialog,which) -> {
                if (!local) {
                    View selected=placement.findViewById(placement.getCheckedRadioButtonId());
                    if (selected==null) return;
                    preferences.edit().putBoolean("star:"+device.id(),pin.isChecked())
                        .putString("group:"+device.id(),selected.getTag().toString()).apply();
                }
                String name = clean(entry.getText().toString());
                if (name.isEmpty()) preferences.edit().remove(key).apply();
                else preferences.edit().putString(key,name).apply();
                changed.run();
            }).show();
    }
}
