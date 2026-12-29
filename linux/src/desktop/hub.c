#include <gtk/gtk.h>
#include <signal.h>
#include <glib/gstdio.h>
#include <string.h>
#include <unistd.h>
#include "panel/tr_panel_state.h"
#include "PasswordAuth.h"
#include "DeviceGroups.h"

extern int alpha_discover_peers(tr_panel_peer_t **peers, size_t *size);
extern bool alpha_local_status(uint16_t port, tr_panel_state_t *state);
extern void alpha_open_peer(const char *url);
static GtkWidget *window, *description, *start_stop, *password, *computers, *address, *device_summary;
static GtkWidget *services,*hidden,*apps_fold,*hidden_fold;
static GPid child;
static gboolean closing, refreshing, running, stopping;
static char program[4096];
static GKeyFile *preferences;
static char *preference_file;

static gint row_order(gconstpointer left,gconstpointer right) {
    GObject *a=G_OBJECT((gpointer)left),*b=G_OBJECT((gpointer)right);
    int diff=GPOINTER_TO_INT(g_object_get_data(a,"rank"))-GPOINTER_TO_INT(g_object_get_data(b,"rank"));
    if (diff) return diff;
    const char *x=g_object_get_data(a,"node"),*y=g_object_get_data(b,"node");
    if (!x || !y) return 0;
    gboolean ax=g_key_file_get_boolean(preferences,"favorite",x,NULL);
    gboolean by=g_key_file_get_boolean(preferences,"favorite",y,NULL);
    if (ax != by) return ax ? -1 : 1;
    gint64 lx=g_key_file_get_int64(preferences,"recent",x,NULL);
    gint64 ly=g_key_file_get_int64(preferences,"recent",y,NULL);
    return lx==ly ? 0 : (lx>ly ? -1 : 1);
}
static void reorder_section(GtkWidget *section) {
    GList *items=gtk_container_get_children(GTK_CONTAINER(section));
    items=g_list_sort(items,row_order);
    int index=0;
    for (GList *p=items;p;p=p->next) gtk_box_reorder_child(GTK_BOX(section),p->data,index++);
    g_list_free(items);
}
static void reorder_devices(void) {
    reorder_section(computers);
    reorder_section(services);
    reorder_section(hidden);
}
static void save_order(void) {
    if (preference_file) {
        char *parent=g_path_get_dirname(preference_file);
        if (g_mkdir_with_parents(parent,0700)==0) g_key_file_save_to_file(preferences,preference_file,NULL);
        g_free(parent);
    }
    reorder_devices();
}
static void toggle_favorite(GtkWidget *button,gpointer data) {
    const char *id=data;
    gboolean on=!g_key_file_get_boolean(preferences,"favorite",id,NULL);
    g_key_file_set_boolean(preferences,"favorite",id,on);
    gtk_button_set_label(GTK_BUTTON(button),on?"★":"☆");
    save_order();
}

static GtkWidget *label(const char *text) {
    GtkWidget *w = gtk_label_new(text);
    gtk_label_set_xalign(GTK_LABEL(w),0);
    gtk_label_set_line_wrap(GTK_LABEL(w),TRUE);
    return w;
}
static void append(GtkWidget *box, GtkWidget *w) {
    gtk_box_pack_start(GTK_BOX(box),w,FALSE,FALSE,0);
}
static void message(const char *msg) {
    GtkWidget *alert = gtk_message_dialog_new(GTK_WINDOW(window), GTK_DIALOG_MODAL,
        GTK_MESSAGE_INFO, GTK_BUTTONS_CLOSE,"%s",msg);
    gtk_dialog_run(GTK_DIALOG(alert));
    gtk_widget_destroy(alert);
}
static void open_device(GtkWidget *button, gpointer data) {
    const char *raw = data ? data : gtk_entry_get_text(GTK_ENTRY(address));
    char *host = g_ascii_strdown(raw,-1);
    g_strstrip(host);
    const char *name = g_str_has_prefix(host,"https://") ? host+8 : host;
    if (!g_regex_match_simple("^[a-z0-9-]{1,63}\\.[a-z0-9-]{1,63}\\.ts\\.net(:[0-9]{1,5})?/?$",name,0,0)) {
        message("Tailscale HTTPS 주소를 입력하세요.");
    } else {
        char *url = g_strdup_printf("https://%.*s%s",(int)strcspn(name,"/"),name,
            strchr(name,':')?"":":7443");
        const char *id=g_object_get_data(G_OBJECT(button),"node");
        if (id) {
            g_key_file_set_int64(preferences,"recent",id,g_get_real_time());
            save_order();
        }
        alpha_open_peer(url);
        g_free(url);
    }
    g_free(host);
}
static void clear_secret(char *buffer, size_t length) {
    volatile char *p=buffer;
    while (length--) *p++=0;
}
static void update_password(GtkWidget *button, gpointer data) {
    (void)button;(void)data;
    GtkWidget *dialog = gtk_dialog_new_with_buttons("원격 접속 비밀번호", GTK_WINDOW(window),
        GTK_DIALOG_MODAL,"취소",GTK_RESPONSE_CANCEL,"저장",GTK_RESPONSE_ACCEPT,NULL);
    GtkWidget *box = gtk_dialog_get_content_area(GTK_DIALOG(dialog));
    gtk_container_set_border_width(GTK_CONTAINER(box),20);
    gtk_box_set_spacing(GTK_BOX(box),10);
    append(box,label("8자 이상의 비밀번호를 두 번 입력하세요. 변경하면 기존 접속이 끊깁니다."));
    GtkWidget *one=gtk_entry_new(), *two=gtk_entry_new();
    gtk_entry_set_visibility(GTK_ENTRY(one),FALSE);
    gtk_entry_set_visibility(GTK_ENTRY(two),FALSE);
    gtk_entry_set_input_purpose(GTK_ENTRY(one),GTK_INPUT_PURPOSE_PASSWORD);
    gtk_entry_set_input_purpose(GTK_ENTRY(two),GTK_INPUT_PURPOSE_PASSWORD);
    append(box,one);append(box,two);
    gtk_widget_show_all(dialog);
    gboolean save=gtk_dialog_run(GTK_DIALOG(dialog))==GTK_RESPONSE_ACCEPT;
    char record[TR_AUTH_RECORD_CAP]={0};
    const char *value=gtk_entry_get_text(GTK_ENTRY(one));
    gboolean valid = save && g_utf8_strlen(value,-1)>=8 &&
        !strcmp(value,gtk_entry_get_text(GTK_ENTRY(two))) && tr_password_hash(value,strlen(value),record);
    gtk_entry_set_text(GTK_ENTRY(one),"");
    gtk_entry_set_text(GTK_ENTRY(two),"");
    gtk_widget_destroy(dialog);
    if (valid) {
        int status=0;
        char response[2048];
        valid=tr_panel_local_http_request(7442,"POST","/api/password",record,5000,response,
            sizeof response,NULL,NULL,&status) && status==200;
    }
    clear_secret(record,sizeof record);
    if (save) message(valid?"비밀번호를 저장했습니다.":"공유 상태와 두 비밀번호를 확인하세요.");
}
static void host_closed(GPid pid,gint code,gpointer data) {
    (void)data;
    child=0;
    g_spawn_close_pid(pid);
    if (!closing && !stopping && code!=0)
        message("공유를 시작하지 못했습니다. 화면 공유 승인, Tailscale 또는 포트 상태를 확인하세요.");
    stopping=FALSE;
}
static void start_host(GtkWidget *button,gpointer data) {
    (void)button;(void)data;
    if (child) {
        stopping=TRUE;
        kill(child,SIGTERM);
        return;
    }
    if (running) return;
    char *args[]={program,"up",NULL};
    if (g_spawn_async(NULL,args,NULL,G_SPAWN_DO_NOT_REAP_CHILD,NULL,NULL,&child,NULL))
        g_child_watch_add(child,host_closed,NULL);
    else message("공유 프로세스를 시작하지 못했습니다.");
}
static gboolean poll_status(gpointer data) {
    (void)data;
    tr_panel_state_t *state=g_new0(tr_panel_state_t,1);
    running=alpha_local_status(7442,state);
    char *text;
    if (running && state->network_error[0]) text=g_strdup(state->network_error);
    else if (running) text=g_strdup_printf("%s\n%s   ·   접속 %d대",state->url,
        state->password_set?"비밀번호 설정됨":"비밀번호를 설정해야 연결됩니다",state->active_sessions);
    else text=g_strdup(child?"화면 공유 승인을 기다리고 있습니다…":"공유가 꺼져 있습니다.");
    gtk_label_set_text(GTK_LABEL(description),text);
    g_free(text);g_free(state);
    gtk_button_set_label(GTK_BUTTON(start_stop),child?"공유 중지":running?"다른 창에서 공유 중":"공유 시작");
    gtk_widget_set_sensitive(start_stop,!running || child!=0);
    gtk_widget_set_sensitive(password,running);
    return G_SOURCE_CONTINUE;
}
typedef struct { tr_panel_peer_t *items; size_t count; gboolean failed; } Discovery;
static Discovery *inventory;
static void render_directory(void);
static alpha_place get_place(const char *id) {
    int choice=g_key_file_get_integer(preferences,"placement",id,NULL);
    return choice>=AR_AUTOMATIC && choice<=AR_HIDDEN ? (alpha_place)choice : AR_AUTOMATIC;
}
static void change_place(const char *id,alpha_place place) {
    if (place==AR_AUTOMATIC) g_key_file_remove_key(preferences,"placement",id,NULL);
    else g_key_file_set_integer(preferences,"placement",id,(int)place);
    save_order();
    render_directory();
}
static void show_details(GtkWidget *button,gpointer data) {
    (void)data;
    // A refresh may replace every row while the modal sheet is open.
    char *id=g_strdup(g_object_get_data(G_OBJECT(button),"node"));
    GtkWidget *dialog=gtk_dialog_new_with_buttons("기기 정보와 연결 안내",GTK_WINDOW(window),
        GTK_DIALOG_MODAL|GTK_DIALOG_DESTROY_WITH_PARENT,"취소",GTK_RESPONSE_CANCEL,"저장",GTK_RESPONSE_OK,NULL);
    GtkWidget *box=gtk_dialog_get_content_area(GTK_DIALOG(dialog));
    gtk_container_set_border_width(GTK_CONTAINER(box),18);
    gtk_box_set_spacing(GTK_BOX(box),12);
    GtkWidget *note=label(g_object_get_data(G_OBJECT(button),"info"));
    gtk_label_set_max_width_chars(GTK_LABEL(note),42);
    gtk_label_set_line_wrap_mode(GTK_LABEL(note),PANGO_WRAP_WORD_CHAR);
    append(box,note);
    GtkWidget *menu=gtk_combo_box_text_new();
    const char *options[]={"자동 분류","내 기기에 표시","앱 및 서비스로 이동","기기 숨기기"};
    for (int i=0;i<=AR_HIDDEN;i++) gtk_combo_box_text_append_text(GTK_COMBO_BOX_TEXT(menu),options[i]);
    gtk_combo_box_set_active(GTK_COMBO_BOX(menu),get_place(id));
    append(box,menu);
    append(box,label("이 컴퓨터의 목록에만 적용됩니다."));
    gtk_widget_show_all(dialog);
    int result=gtk_dialog_run(GTK_DIALOG(dialog));
    if (result==GTK_RESPONSE_OK && !closing) {
        int index=gtk_combo_box_get_active(GTK_COMBO_BOX(menu));
        if (index>=AR_AUTOMATIC && index<=AR_HIDDEN) change_place(id,(alpha_place)index);
    }
    if (!closing) gtk_widget_destroy(dialog);
    g_free(id);
}
static void restore_device(GtkWidget *button,gpointer data) {
    (void)data;
    char *id=g_strdup(g_object_get_data(G_OBJECT(button),"node"));
    change_place(id,AR_AUTOMATIC);
    g_free(id);
}
static void details_button(GtkWidget *button,const char *id,const char *info) {
    g_object_set_data_full(G_OBJECT(button),"node",g_strdup(id),g_free);
    g_object_set_data_full(G_OBJECT(button),"info",g_strdup(info),g_free);
    g_signal_connect(button,"clicked",G_CALLBACK(show_details),NULL);
}
static void clear_section(GtkWidget *box) {
    GList *rows=gtk_container_get_children(GTK_CONTAINER(box));
    for (GList *n=rows;n;n=n->next) gtk_widget_destroy(n->data);
    g_list_free(rows);
}
static void set_fold(GtkWidget *fold,const char *title,size_t count) {
    char *name=g_strdup_printf("%s   %zu",title,count);
    gtk_expander_set_label(GTK_EXPANDER(fold),name);
    g_free(name);
    if (count) gtk_widget_show_all(fold); else gtk_widget_hide(fold);
}
static void render_directory(void) {
    if (!inventory || closing) return;
    Discovery *list=inventory;
    clear_section(computers);
    clear_section(services);
    clear_section(hidden);
    size_t control=0,watch=0,main_count=0,app_count=0,hidden_count=0;
    alpha_registration *nodes=g_new0(alpha_registration,list->count);
    alpha_group *groups=g_new0(alpha_group,list->count);
    for (size_t i=0;i<list->count;i++) {
        const tr_panel_peer_t *p=&list->items[i];
        char *key=g_uri_escape_string(p->id,NULL,FALSE);
        nodes[i]=(alpha_registration){p->id,p->dns,p->platform,p->vpn_node_id,
            p->online && p->issue==AR_OK && !strncmp(p->url,"https://",8),get_place(key)};
        g_free(key);
    }
    alpha_group_registrations(nodes,list->count,groups);
    for (size_t i=0;i<list->count;i++) {
        if (groups[i].combined) continue;
        const tr_panel_peer_t *peer=&list->items[groups[i].route];
        bool available=nodes[groups[i].route].available;
        bool conceal=groups[i].section==AR_HIDDEN,app=groups[i].section==AR_APPS;
        if (conceal) hidden_count++;
        else if (app) app_count++;
        else {
            main_count++;
            if (available) { if (peer->view_only) watch++; else control++; }
        }
        const char *role=peer->device_label[0] ? peer->device_label : "기기";
        const char *why=conceal?"다시 표시":available?(peer->view_only ? "보기 전용" : "제어하기"):
            alpha_issue_label(peer->issue,true);
        char *caption=app && !available ? g_strdup_printf("%s   ·   앱 및 서비스\n%s",peer->hostname,why) :
            g_strdup_printf("%s   ·   이 PC → %s%s\n%s%s",peer->hostname,role,
            i==groups[i].route?"":" · 통합됨",why,!available && !conceal?"   ·   연결 안내":"");
        GtkWidget *text=label(caption);
        g_free(caption);
        gtk_label_set_line_wrap_mode(GTK_LABEL(text),PANGO_WRAP_WORD_CHAR);
        GtkWidget *line=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,6);
        char *id=g_uri_escape_string(nodes[i].id,NULL,FALSE);
        g_object_set_data_full(G_OBJECT(line),"node",id,g_free);
        int rank=available ? (peer->view_only?1:0) : (peer->issue==AR_OFFLINE?3:2);
        g_object_set_data(G_OBJECT(line),"rank",GINT_TO_POINTER(rank));
        char *info=g_strdup_printf("%s\n%s\n\n%s",peer->hostname,peer->dns,
            available ? why : alpha_setup_help(peer->issue,peer->platform,app,true));
        GtkWidget *row=gtk_button_new();
        gtk_container_add(GTK_CONTAINER(row),text);
        gtk_widget_set_tooltip_text(row,peer->dns);
        if (conceal) {
            g_object_set_data_full(G_OBJECT(row),"node",g_strdup(id),g_free);
            g_signal_connect(row,"clicked",G_CALLBACK(restore_device),NULL);
        } else if (available) {
            char *destination=g_strdup(peer->url);
            g_object_set_data_full(G_OBJECT(row),"url",destination,g_free);
            g_signal_connect(row,"clicked",G_CALLBACK(open_device),destination);
            g_object_set_data_full(G_OBJECT(row),"node",g_strdup(id),g_free);
        } else {
            gtk_button_set_relief(GTK_BUTTON(row),GTK_RELIEF_NONE);
            details_button(row,id,info);
        }
        gtk_box_pack_start(GTK_BOX(line),row,TRUE,TRUE,0);
        GtkWidget *pin=gtk_button_new_with_label(g_key_file_get_boolean(preferences,"favorite",id,NULL)?"★":"☆");
        gtk_widget_set_tooltip_text(pin,"즐겨찾기 추가 또는 해제");
        g_signal_connect(pin,"clicked",G_CALLBACK(toggle_favorite),id);
        append(line,pin);
        GtkWidget *more=gtk_button_new_from_icon_name("dialog-information-symbolic",GTK_ICON_SIZE_BUTTON);
        gtk_widget_set_tooltip_text(more,"기기 정보와 목록 관리");
        details_button(more,id,info);
        g_free(info);
        append(line,more);
        append(conceal?hidden:app?services:computers,line);
    }
    g_free(nodes);
    g_free(groups);
    reorder_devices();
    char *summary=g_strdup_printf("내 기기 %zu대   ·   제어 가능 %zu   ·   보기 전용 %zu   ·   연결 불가 %zu",
                                  main_count,control,watch,main_count-control-watch);
    gtk_label_set_text(GTK_LABEL(device_summary),list->failed ? "Tailscale 목록을 불러올 수 없습니다." : summary);
    g_free(summary);
    if (!list->count) append(computers,label(list->failed ?
        "이 PC의 Tailscale 로그인과 연결을 확인하세요." : "같은 계정에서 확인된 다른 기기가 없습니다."));
    gtk_widget_show_all(computers);
    set_fold(apps_fold,"앱 및 서비스",app_count);
    set_fold(hidden_fold,"숨긴 기기",hidden_count);
}
static void free_discovery(Discovery *list) {
    if (list) {free(list->items);g_free(list);}
}
static gboolean discovered(gpointer data) {
    refreshing=FALSE;
    if (closing) {free_discovery(data);return G_SOURCE_REMOVE;}
    free_discovery(inventory);
    inventory=data;
    render_directory();
    return G_SOURCE_REMOVE;
}
static gpointer discover(gpointer arg) {
    (void)arg;
    Discovery *list=g_new0(Discovery,1);
    list->failed=alpha_discover_peers(&list->items,&list->count)!=0;
    g_idle_add(discovered,list);
    return NULL;
}
static gboolean refresh(gpointer data) {
    (void)data;
    if (!refreshing && !closing) {
        refreshing=TRUE;
        g_thread_unref(g_thread_new("alpha-discovery",discover,NULL));
    }
    return G_SOURCE_CONTINUE;
}
static void stop(GtkWidget *w, gpointer data) {
    (void)w;(void)data;
    closing=TRUE;
    if (child) kill(child,SIGTERM);
    gtk_main_quit();
}
static gboolean smoke_done(gpointer data) {
    (void)data;
    gtk_widget_destroy(window);
    return FALSE;
}
int alpha_hub(bool smoke) {
    ssize_t len=readlink("/proc/self/exe",program,sizeof program-1);
    if (len<1 || !gtk_init_check(NULL,NULL)) return 1;
    program[len]=0;
    preferences=g_key_file_new();
    if (!smoke) {
        preference_file=g_build_filename(g_get_user_config_dir(),"alpharemote","device-order.ini",NULL);
        g_key_file_load_from_file(preferences,preference_file,G_KEY_FILE_NONE,NULL);
    }
    window=gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_title(GTK_WINDOW(window),"Alpha Remote");
    gtk_window_set_default_size(GTK_WINDOW(window),550,470);
    gtk_container_set_border_width(GTK_CONTAINER(window),24);
    GtkWidget *box=gtk_box_new(GTK_ORIENTATION_VERTICAL,12);
    gtk_container_add(GTK_CONTAINER(window),box);
    GtkWidget *title=label("");
    gtk_label_set_markup(GTK_LABEL(title),"<span size='xx-large' weight='bold'>Alpha Remote</span>");
    append(box,title);
    append(box,label("이 컴퓨터 공유"));
    description=label("공유 상태 확인 중…");
    gtk_label_set_selectable(GTK_LABEL(description),TRUE);
    append(box,description);
    GtkWidget *buttons=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,8);
    start_stop=gtk_button_new_with_label("공유 시작");
    password=gtk_button_new_with_label("비밀번호 설정");
    g_signal_connect(start_stop,"clicked",G_CALLBACK(start_host),NULL);
    g_signal_connect(password,"clicked",G_CALLBACK(update_password),NULL);
    append(buttons,start_stop);append(buttons,password);append(box,buttons);
    append(box,gtk_separator_new(GTK_ORIENTATION_HORIZONTAL));
    device_summary=label("내 Tailscale 기기");
    append(box,device_summary);
    computers=gtk_box_new(GTK_ORIENTATION_VERTICAL,6);
    GtkWidget *scroll=gtk_scrolled_window_new(NULL,NULL);
    GtkWidget *all=gtk_box_new(GTK_ORIENTATION_VERTICAL,10);
    services=gtk_box_new(GTK_ORIENTATION_VERTICAL,6);
    hidden=gtk_box_new(GTK_ORIENTATION_VERTICAL,6);
    apps_fold=gtk_expander_new("앱 및 서비스");
    hidden_fold=gtk_expander_new("숨긴 기기");
    gtk_container_add(GTK_CONTAINER(apps_fold),services);
    gtk_container_add(GTK_CONTAINER(hidden_fold),hidden);
    append(all,computers);
    append(all,apps_fold);
    append(all,hidden_fold);
    gtk_container_add(GTK_CONTAINER(scroll),all);
    gtk_box_pack_start(GTK_BOX(box),scroll,TRUE,TRUE,0);
    append(computers,label("내 기기와 공유 상태를 확인하고 있습니다…"));
    GtkWidget *row=gtk_box_new(GTK_ORIENTATION_HORIZONTAL,8);
    address=gtk_entry_new();
    gtk_entry_set_placeholder_text(GTK_ENTRY(address),"desktop.example.ts.net:7443");
    gtk_box_pack_start(GTK_BOX(row),address,TRUE,TRUE,0);
    GtkWidget *connect=gtk_button_new_with_label("연결");
    append(row,connect);append(box,row);
    g_signal_connect(connect,"clicked",G_CALLBACK(open_device),NULL);
    g_signal_connect(address,"activate",G_CALLBACK(open_device),NULL);
    g_signal_connect(window,"destroy",G_CALLBACK(stop),NULL);
    gtk_widget_show_all(window);
    gtk_widget_hide(apps_fold);
    gtk_widget_hide(hidden_fold);
    if (smoke) {
        Discovery *fixture=g_new0(Discovery,1);
        fixture->count=6;
        fixture->items=calloc(fixture->count,sizeof(*fixture->items));
        if (!fixture->items) return 1;
        for (size_t i=0;i<fixture->count;i++) {
            tr_panel_peer_t *peer=&fixture->items[i];
            snprintf(peer->id,sizeof(peer->id),"fixture-%zu",i);
            snprintf(peer->hostname,sizeof(peer->hostname),"Example %zu",i);
            peer->online=i<2;
            peer->view_only=i==1;
            peer->issue=i==2 ? AR_PASSWORD : i==3 ? AR_OFFLINE : AR_OK;
            if (peer->online) snprintf(peer->url,sizeof(peer->url),"https://test.example.ts.net:7443");
        }
        snprintf(fixture->items[1].platform,32,"android");
        snprintf(fixture->items[1].vpn_node_id,128,"fixture-4");
        snprintf(fixture->items[4].platform,32,"android");
        snprintf(fixture->items[5].platform,32,"android");
        snprintf(fixture->items[5].dns,256,"droidpod.example.ts.net");
        discovered(fixture);
        if (!gtk_widget_get_visible(apps_fold) || gtk_expander_get_expanded(GTK_EXPANDER(apps_fold))) return 4;
        change_place("fixture-4",AR_HIDDEN);
        if (!gtk_widget_get_visible(hidden_fold) ||
            !strstr(gtk_label_get_text(GTK_LABEL(device_summary)),"내 기기 3대")) return 5;
        change_place("fixture-4",AR_AUTOMATIC);
        if (gtk_widget_get_visible(hidden_fold)) return 6;
        GList *rows=gtk_container_get_children(GTK_CONTAINER(computers));
        if (g_list_length(rows)!=4 || !strstr(gtk_label_get_text(GTK_LABEL(device_summary)),"연결 불가 2")) return 2;
        for (int i=0;i<4;i++) {
            GList *parts=gtk_container_get_children(GTK_CONTAINER(g_list_nth_data(rows,i)));
            if (!GTK_IS_BUTTON(parts->data) ||
                (g_object_get_data(G_OBJECT(parts->data),"url")!=NULL)!=(i<2)) return 3;
            g_list_free(parts);
        }
        g_list_free(rows);
        g_timeout_add(500,smoke_done,NULL);
    }
    else {
        refresh(NULL);poll_status(NULL);
        g_timeout_add_seconds(8,refresh,NULL);
        g_timeout_add_seconds(2,poll_status,NULL);
    }
    gtk_main();
    free_discovery(inventory);
    inventory=NULL;
    g_key_file_free(preferences);
    g_free(preference_file);
    return 0;
}
