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

/** Preserve registered rows, but only verified origins can open the viewer. */
final class DeviceList {
    interface Select { void open(URI origin, String name, boolean readOnly); }
    private record Row(URI address, String title, String kind, String hint, String type, boolean readOnly, String id, String issue, boolean favorite) {}
    private final Context context;
    private final LinearLayout list;
    private final TextView status, guide, directoryStatus;
    private final View linkDirectory;
    private String source = "";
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
        directoryStatus = home.findViewById(R.id.directoryStatus);
        linkDirectory = home.findViewById(R.id.linkDirectory);
        emptyHint = () -> {
            if (waiting && list.getChildCount() == 0) guide.setText(R.string.scan_empty);
        };
    }

    void reset() {
        guide.removeCallbacks(emptyHint);
        waiting = false;
        rows = null;
        source = "";
        linkDirectory.setEnabled(true);
    }

    void render(boolean vpn, List<HostDiscovery.Computer> devices, URI own) {
        render(vpn,devices,own,"announced","");
    }

    void render(boolean vpn,List<HostDiscovery.Computer> devices,URI own,String state,String local) {
        if (!state.equals(source)) {
            rows = null;
            source = state;
            guide.removeCallbacks(emptyHint);
        }
        boolean linked = "linked".equals(state);
        boolean link = "link".equals(state) || "login".equals(state);
        linkDirectory.setVisibility(link && vpn ? View.VISIBLE : View.GONE);
        String subtitle = switch (state) {
            case "link","login" -> context.getString(R.string.directory_link);
            case "error" -> context.getString(R.string.directory_error);
            case "account" -> context.getString(R.string.directory_account);
            case "connecting" -> context.getString(R.string.directory_wait);
            case "linked" -> local.isEmpty() ? "" : context.getString(R.string.directory_me,local);
            default -> "";
        };
        directoryStatus.setVisibility(subtitle.isEmpty()?View.GONE:View.VISIBLE);
        directoryStatus.setText(subtitle);
        ArrayList<HostDiscovery.Computer> visible = new ArrayList<>();
        HashMap<String,Integer> counts = new HashMap<>();
        for (HostDiscovery.Computer d : devices) {
            if (own != null && d.address()!=null && own.getHost().equalsIgnoreCase(d.address().getHost())) continue;
            visible.add(d);
            String name = DeviceLabels.destination(context, d);
            counts.put(name, counts.getOrDefault(name, 0)+1);
        }
        if (visible.isEmpty()) {
            if (rows != null && rows.isEmpty() && waiting == (vpn && !linked)) return;
            rows = java.util.Collections.emptyList();
            list.removeAllViews();
            status.setText(R.string.list_title);
            guide.setText(!vpn ? R.string.no_vpn : linked ? R.string.directory_empty : R.string.scanning);
            guide.removeCallbacks(emptyHint);
            waiting = vpn && !linked;
            if (waiting) guide.postDelayed(emptyHint, 15000);
            return;
        }
        DeviceLabels.prioritize(context,visible);
        ArrayList<Row> next = new ArrayList<>();
        String localName = DeviceLabels.local(context);
        for (HostDiscovery.Computer device : visible) {
            String name = DeviceLabels.destination(context, device);
            boolean ambiguous = counts.getOrDefault(name, 0)>1 || name.equals(device.kind())
                || name.equalsIgnoreCase(localName);
            String shortName = device.address()==null ? "" : DeviceLabels.shortHost(device.address());
            String hint = ambiguous || (linked && !shortName.equalsIgnoreCase(name)) ? shortName : "";
            next.add(new Row(device.address(), name, device.kind(), hint, device.deviceType(), device.viewOnly(), device.id(), device.issue(),DeviceLabels.favorite(context,device)));
        }
        if (next.equals(rows)) return;
        rows = next;
        waiting = false;
        guide.removeCallbacks(emptyHint);
        list.removeAllViews();
        int control=0, watch=0, checking=0;
        for (HostDiscovery.Computer device:visible) {
            if (device.connectable()) { if (device.viewOnly()) watch++; else control++; }
            else if ("checking".equals(device.issue())) checking++;
        }
        status.setText(context.getString(linked ? R.string.inventory_title : R.string.found,next.size()));
        if (linked) {
            String summary=context.getString(R.string.inventory_counts,control,watch,next.size()-control-watch-checking);
            guide.setText(checking==0 ? summary : context.getString(R.string.inventory_checking,summary,checking));
        } else guide.setText(R.string.guide);
        for (int i=0; i<next.size(); i++) add(next.get(i), visible.get(i));
    }

    private void add(Row model, HostDiscovery.Computer device) {
        View row = LayoutInflater.from(context).inflate(R.layout.device_row, list, false);
        String direction = context.getString(R.string.device_label, DeviceLabels.role(context), model.kind());
        TextView title = row.findViewById(R.id.deviceName);
        title.setText(model.favorite() ? context.getString(R.string.favorite_title,model.title()) : model.title());
        ((TextView)row.findViewById(R.id.deviceRoute)).setText(direction);
        TextView hint = row.findViewById(R.id.deviceHint);
        hint.setVisibility(model.hint().isEmpty() ? View.GONE : View.VISIBLE);
        hint.setText(model.hint());
        boolean enabled = device.connectable();
        TextView explanation = row.findViewById(R.id.deviceReason);
        String detail = !enabled ? DeviceAvailability.message(model.issue()) :
            !model.readOnly() ? "" :
            "ios".equals(device.platform()) ? context.getString(R.string.ios_watch_only) :
            "android".equals(device.platform()) ? context.getString(R.string.android_watch_only) : "";
        if (("android".equals(device.platform()) || "ios".equals(device.platform())) &&
                ("unreachable".equals(model.issue()) || "timeout".equals(model.issue()))) {
            detail += " "+context.getString(R.string.multiple_mobile_nodes);
        }
        explanation.setVisibility(detail.isEmpty()?View.GONE:View.VISIBLE);
        explanation.setText(detail);
        String status = DeviceAvailability.state(model.issue());
        if (!enabled) {
            ((TextView)row.findViewById(R.id.deviceRoute)).setText(context.getString(R.string.route_state,direction,status));
            title.setTextColor(0xFFD0DBE9);
        }
        TextView action = row.findViewById(R.id.deviceAction);
        action.setText(model.readOnly() ? R.string.action_watch : R.string.action_control);
        action.setTextColor(model.readOnly() ? 0xffffcd80 : 0xff77ecd2);
        if (!enabled) {
            action.setText("checking".equals(model.issue())?status:context.getString(R.string.cannot_connect));
            action.setTextColor(0xFFA6B7CA);
        }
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
            default -> ("android".equals(device.platform()) || "ios".equals(device.platform()))
                ? R.drawable.device_phone : R.drawable.device_desktop;
        };
        ((ImageView)row.findViewById(R.id.deviceIcon)).setImageResource(icon);
        row.setContentDescription(model.title()+", "+(enabled ? direction : model.kind()+", "+status)+", "+action.getText()+", "+detail+
            (model.hint().isEmpty() ? "" : ", "+model.hint()));
        row.setClickable(enabled);
        row.setFocusable(enabled);
        if (enabled) row.setOnClickListener(v -> {
            if (rows != null && rows.contains(model) && row.getParent()==list) {
                DeviceLabels.opened(context,model.id());
                select.open(model.address(),model.title(),model.readOnly());
            }
        });
        View info = row.findViewById(R.id.deviceInfo);
        if (model.address()==null) info.setVisibility(View.GONE);
        info.setContentDescription(context.getString(R.string.device_info, model.title()));
        if (model.address()!=null) info.setOnClickListener(v -> DeviceLabels.rename(context, device, refresh));
        list.addView(row);
    }
}
