package kr.local.alpharemote;

import android.content.Context;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

/** Render only verified origins. Keep the same views when only the last-seen time changes. */
final class DeviceList {
    interface Select { void open(URI origin, String name, boolean readOnly); }
    private record Row(URI address, String title, String kind, String hint, String type, boolean readOnly) {}
    private final Context context;
    private final LinearLayout list;
    private final TextView status, guide;
    private final Select select;
    private final Runnable refresh;
    private List<Row> rows;
    private boolean waiting;
    private final Runnable emptyHint;

    DeviceList(View home, Select select, Runnable refresh) {
        this.context = home.getContext();
        this.select = select;
        this.refresh = refresh;
        list = home.findViewById(R.id.devices);
        status = home.findViewById(R.id.discoveryState);
        guide = home.findViewById(R.id.guide);
        emptyHint = () -> {
            if (waiting && list.getChildCount() == 0) guide.setText(R.string.scan_empty);
        };
    }

    void reset() {
        guide.removeCallbacks(emptyHint);
        waiting = false;
        rows = null;
    }

    void render(boolean vpn, List<HostDiscovery.Computer> devices, URI own) {
        ArrayList<HostDiscovery.Computer> visible = new ArrayList<>();
        HashMap<String,Integer> counts = new HashMap<>();
        for (HostDiscovery.Computer d : devices) {
            if (own != null && own.getHost().equalsIgnoreCase(d.address().getHost())) continue;
            visible.add(d);
            String name = DeviceLabels.destination(context, d);
            counts.put(name, counts.getOrDefault(name, 0)+1);
        }
        if (visible.isEmpty()) {
            if (rows != null && rows.isEmpty() && waiting == vpn) return;
            rows = java.util.Collections.emptyList();
            list.removeAllViews();
            status.setText(R.string.list_title);
            guide.setText(vpn ? R.string.scanning : R.string.no_vpn);
            guide.removeCallbacks(emptyHint);
            waiting = vpn;
            if (vpn) guide.postDelayed(emptyHint, 15000);
            return;
        }
        ArrayList<Row> next = new ArrayList<>();
        String local = DeviceLabels.local(context);
        for (HostDiscovery.Computer device : visible) {
            String name = DeviceLabels.destination(context, device);
            boolean ambiguous = counts.getOrDefault(name, 0)>1 || name.equals(device.kind())
                || name.equalsIgnoreCase(local);
            String hint = ambiguous ? DeviceLabels.shortHost(device.address()) : "";
            next.add(new Row(device.address(), name, device.kind(), hint, device.deviceType(), device.viewOnly()));
        }
        if (next.equals(rows)) return;
        rows = next;
        waiting = false;
        guide.removeCallbacks(emptyHint);
        list.removeAllViews();
        status.setText(context.getString(R.string.found, next.size()));
        guide.setText(R.string.guide);
        for (int i=0; i<next.size(); i++) add(next.get(i), visible.get(i));
    }

    private void add(Row model, HostDiscovery.Computer device) {
        View row = LayoutInflater.from(context).inflate(R.layout.device_row, list, false);
        String direction = context.getString(R.string.device_label, DeviceLabels.role(context), model.kind());
        TextView title = row.findViewById(R.id.deviceName);
        title.setText(model.title());
        ((TextView)row.findViewById(R.id.deviceRoute)).setText(direction);
        TextView hint = row.findViewById(R.id.deviceHint);
        hint.setVisibility(model.hint().isEmpty() ? View.GONE : View.VISIBLE);
        hint.setText(model.hint());
        TextView action = row.findViewById(R.id.deviceAction);
        action.setText(model.readOnly() ? R.string.action_watch : R.string.action_control);
        action.setTextColor(model.readOnly() ? 0xffffcd80 : 0xff77ecd2);
        // Make room for both the model and its mode in narrow split-screen windows.
        LinearLayout details = (LinearLayout)title.getParent();
        LinearLayout parent = (LinearLayout)row;
        LinearLayout.LayoutParams normal = (LinearLayout.LayoutParams)action.getLayoutParams();
        row.addOnLayoutChangeListener((v,l,t,r,b,oldL,oldT,oldR,oldB) -> {
            float scale = context.getResources().getDisplayMetrics().density;
            float font = context.getResources().getConfiguration().fontScale;
            boolean compact = r-l < 342 * scale * Math.max(1f,font);
            if (compact == (action.getParent() == details)) return;
            ((LinearLayout)action.getParent()).removeView(action);
            if (compact) {
                action.setGravity(Gravity.START);
                action.setMaxWidth(Integer.MAX_VALUE);
                details.addView(action,new LinearLayout.LayoutParams(-1,-2));
            } else {
                action.setGravity(Gravity.CENTER);
                action.setMaxWidth(Math.round(82*scale));
                parent.addView(action,2,normal);
            }
        });
        int icon = switch (model.type()) {
            case "tablet" -> R.drawable.device_tablet;
            case "phone", "mobile" -> R.drawable.device_phone;
            case "laptop" -> R.drawable.device_laptop;
            default -> R.drawable.device_desktop;
        };
        ((ImageView)row.findViewById(R.id.deviceIcon)).setImageResource(icon);
        row.setContentDescription(model.title()+", "+direction+", "+action.getText()+
            (model.hint().isEmpty() ? "" : ", "+model.hint()));
        row.setOnClickListener(v -> select.open(model.address(), model.title(), model.readOnly()));
        View info = row.findViewById(R.id.deviceInfo);
        info.setContentDescription(context.getString(R.string.device_info, model.title()));
        info.setOnClickListener(v -> DeviceLabels.rename(context, device, refresh));
        list.addView(row);
    }
}
