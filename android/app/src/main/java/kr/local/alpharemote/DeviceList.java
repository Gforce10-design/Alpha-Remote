package kr.local.alpharemote;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.Button;
import java.util.EnumSet;
import static kr.local.alpharemote.DeviceGroups.Place;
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
    private record Row(URI address, String title, String kind, String hint, String type, boolean readOnly, String id, String issue, boolean favorite,
                       String routeID, Place place, String platform) {}
    private final EnumSet<Place> expanded=EnumSet.noneOf(Place.class);
    private List<DeviceGroups.Item> items = java.util.Collections.emptyList();
    private final Context context;
    private final LinearLayout list;
    private final TextView status, guide, directoryStatus;
    private final View linkDirectory;
    private String source = "";
    private final Select select;
    private final Runnable refresh;
    private List<Row> rows;
    private Runnable refreshLocal = () -> {};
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
        refreshLocal = () -> {};
        items = java.util.Collections.emptyList();
        linkDirectory.setEnabled(true);
    }

    void render(boolean vpn, List<HostDiscovery.Computer> devices, URI own) {
        render(vpn,devices,own,"announced","");
    }

    void render(boolean vpn,List<HostDiscovery.Computer> devices,URI own,String state,String local) {
        // Reapply local presentation preferences to the latest live list. Do
        // not reauthorize or interrupt discovery for a hide, restore or alias.
        refreshLocal = () -> render(vpn,devices,own,state,local);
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
        }
        if (visible.isEmpty()) {
            if (rows != null && rows.isEmpty() && waiting == (vpn && !linked)) return;
            rows = java.util.Collections.emptyList();
            items = java.util.Collections.emptyList();
            list.removeAllViews();
            status.setText(R.string.list_title);
            guide.setText(!vpn ? R.string.no_vpn : linked ? R.string.directory_empty : R.string.scanning);
            guide.removeCallbacks(emptyHint);
            waiting = vpn && !linked;
            if (waiting) guide.postDelayed(emptyHint, 15000);
            return;
        }
        var grouped=DeviceGroups.group(visible,id -> DeviceLabels.place(context,id));
        DeviceLabels.prioritizeGroups(context,grouped);
        for (var item:grouped) {
            String name=DeviceLabels.destination(context,item);
            counts.put(name, counts.getOrDefault(name,0)+1);
        }
        ArrayList<Row> next = new ArrayList<>();
        String localName = DeviceLabels.local(context);
        for (var item:grouped) {
            var device=item.route();
            String name = DeviceLabels.destination(context, item);
            boolean ambiguous = counts.getOrDefault(name, 0)>1 || name.equals(device.kind())
                || name.equalsIgnoreCase(localName);
            String shortName = device.address()==null ? "" : DeviceLabels.shortHost(device.address());
            String hint = item.paired() ? "공유용 등록과 통합  ·  "+shortName :
                ambiguous || (linked && !shortName.equalsIgnoreCase(name)) ? shortName : "";
            if(device.standby())hint=device.connectable()?"항상 대기  ·  비밀번호로 접속  ·  최대 약 3fps":"항상 대기  ·  연결 일시 중지";
            next.add(new Row(device.address(), name, device.kind(), hint, device.deviceType(), device.viewOnly(),
                item.primary().id(), device.issue(), DeviceLabels.favorite(context,item.primary()),
                device.id(),item.place(),device.platform()));
        }
        if (next.equals(rows)) return;
        rows = next;
        items = grouped;
        waiting = false;
        guide.removeCallbacks(emptyHint);
        int control=0, watch=0, checking=0, total=0;
        for (var item:items) {
            if (item.place()!=Place.MAIN) continue;
            total++;
            var device=item.route();
            if (device.connectable()) { if (device.viewOnly()) watch++; else control++; }
            else if ("checking".equals(device.issue())) checking++;
        }
        status.setText(context.getString(linked ? R.string.inventory_title : R.string.found,total));
        if (linked) {
            String summary=context.getString(R.string.inventory_counts,control,watch,total-control-watch-checking);
            guide.setText(checking==0 ? summary : context.getString(R.string.inventory_checking,summary,checking));
        } else guide.setText(R.string.guide);
        redraw();
    }

    private void redraw() {
        list.removeAllViews();
        if (rows==null || rows.size()!=items.size()) return;
        for (Place place:new Place[]{Place.MAIN,Place.APPS,Place.HIDDEN}) {
            int count=0;
            for (Row r:rows) if (r.place()==place) count++;
            if (count==0) {expanded.remove(place); continue;}
            if (place!=Place.MAIN) {
                String title=place==Place.APPS?"앱 및 서비스":"숨긴 기기";
                boolean open=expanded.contains(place);
                Button fold=new Button(context,null,android.R.attr.borderlessButtonStyle);
                fold.setAllCaps(false);
                fold.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
                fold.setMinHeight(Math.round(context.getResources().getDisplayMetrics().density*50));
                fold.setTextColor(0xffb6cdec);
                fold.setText((open ? "▾   " : "▸   ")+title+"   "+count);
                fold.setContentDescription(title+" "+count+"개 "+(open?"접기":"펼치기"));
                fold.setOnClickListener(v->{
                    if (!expanded.add(place)) expanded.remove(place);
                    redraw();
                });
                list.addView(fold,new LinearLayout.LayoutParams(-1,-2));
                if (!open) continue;
            }
            for (int i=0;i<rows.size();i++) if (rows.get(i).place()==place) add(rows.get(i),items.get(i));
        }
    }

    private void add(Row model, DeviceGroups.Item item) {
        HostDiscovery.Computer device=item.route();
        View row = LayoutInflater.from(context).inflate(R.layout.device_row, list, false);
        boolean service=model.place()==Place.APPS && !device.connectable();
        String direction = service ? "앱 및 서비스" :
            context.getString(R.string.device_label, DeviceLabels.role(context), model.kind());
        TextView title = row.findViewById(R.id.deviceName);
        title.setText(model.favorite() ? context.getString(R.string.favorite_title,model.title()) : model.title());
        ((TextView)row.findViewById(R.id.deviceRoute)).setText(direction);
        TextView hint = row.findViewById(R.id.deviceHint);
        hint.setVisibility(model.hint().isEmpty() ? View.GONE : View.VISIBLE);
        hint.setText(model.hint());
        boolean hidden=model.place()==Place.HIDDEN;
        boolean enabled = !hidden && device.connectable();
        TextView explanation = row.findViewById(R.id.deviceReason);
        String detail = hidden ? "이 기기의 목록에서만 숨겼습니다." :
            service ? DeviceAvailability.message(model.issue()) :
            !enabled ? DeviceAvailability.message(model.issue()) :
            !model.readOnly() ? "" :
            "ios".equals(device.platform()) ? context.getString(R.string.ios_watch_only) :
            "android".equals(device.platform()) ? context.getString(R.string.android_watch_only) : "";
        if (!hidden && model.place()==Place.MAIN && ("android".equals(device.platform()) || "ios".equals(device.platform())) &&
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
            action.setText(hidden ? "다시 표시" : "checking".equals(model.issue()) ? status : service ? "기기 정보" : "연결 안내");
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
        ((ImageView)row.findViewById(R.id.deviceIcon)).setImageResource(service ? R.drawable.device_service : icon);
        row.setContentDescription(model.title()+", "+(enabled ? direction : direction+", "+status)+", "+action.getText()+", "+detail+
            (model.hint().isEmpty() ? "" : ", "+model.hint()));
        row.setClickable(enabled);
        row.setFocusable(enabled);
        if (enabled) row.setOnClickListener(v -> {
            if (rows != null && rows.contains(model) && row.getParent()==list) {
                DeviceLabels.opened(context,model.id());
                select.open(model.address(),model.title(),model.readOnly());
            }
        });
        Runnable edit = () -> DeviceLabels.edit(context, item.primary(), device, () -> refreshLocal.run());
        if (!enabled) {
            View.OnClickListener help = v -> {
                if (row.getParent()!=list || rows==null || !rows.contains(model)) return;
                if (hidden) {
                    DeviceLabels.restore(context, model.id());
                    refreshLocal.run();
                    return;
                }
                if (service) {edit.run();return;}
                new AlertDialog.Builder(context).setTitle(model.title()+" · 연결 안내")
                    .setMessage(DeviceAvailability.steps(model.issue(),device.platform(),model.place()==Place.APPS))
                    .setNegativeButton("닫기",null)
                    .setNeutralButton("기기 정보",(d,w)->edit.run())
                    .setPositiveButton("다시 확인",(d,w)->refresh.run()).show();
            };
            details.setOnClickListener(help);
            details.setFocusable(true);
            details.setContentDescription(model.title()+", "+detail+", "+action.getText());
            action.setOnClickListener(help);
            action.setFocusable(true);
            action.setMinHeight(Math.round(48*context.getResources().getDisplayMetrics().density));
            row.findViewById(R.id.deviceIcon).setOnClickListener(help);
        }
        View info = row.findViewById(R.id.deviceInfo);
        info.setContentDescription(context.getString(R.string.device_info, model.title()));
        info.setOnClickListener(v -> { if (row.getParent()==list) edit.run(); });
        list.addView(row);
    }
}
