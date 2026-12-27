#include <gtk/gtk.h>
#include <signal.h>
#include <string.h>
#include <unistd.h>
#include "panel/tr_panel_state.h"
#include "PasswordAuth.h"

extern size_t alpha_discover_peers(tr_panel_peer_t *peers, size_t size);
extern bool alpha_local_status(uint16_t port, tr_panel_state_t *state);
extern void alpha_open_peer(const char *url);
static GtkWidget *window, *description, *start_stop, *password, *computers, *address;
static GPid child;
static gboolean closing, refreshing, running, stopping;
static char program[4096];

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
    (void)button;
    const char *raw = data ? data : gtk_entry_get_text(GTK_ENTRY(address));
    char *host = g_ascii_strdown(raw,-1);
    g_strstrip(host);
    const char *name = g_str_has_prefix(host,"https://") ? host+8 : host;
    if (!g_regex_match_simple("^[a-z0-9-]{1,63}\\.[a-z0-9-]{1,63}\\.ts\\.net(:[0-9]{1,5})?/?$",name,0,0)) {
        message("Tailscale HTTPS 주소를 입력하세요.");
    } else {
        char *url = g_strdup_printf("https://%.*s%s",(int)strcspn(name,"/"),name,
            strchr(name,':')?"":":7443");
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
typedef struct { tr_panel_peer_t items[TR_TS_MAX_PEERS]; size_t count; } Discovery;
static gboolean discovered(gpointer data) {
    Discovery *list=data;
    refreshing=FALSE;
    GList *rows=gtk_container_get_children(GTK_CONTAINER(computers));
    for (GList *n=rows;n;n=n->next) gtk_widget_destroy(n->data);
    g_list_free(rows);
    int found=0;
    for (size_t i=0;i<list->count;i++) {
        tr_panel_peer_t *peer=&list->items[i];
        if (!peer->online || strncmp(peer->url,"https://",8)) continue;
        char *caption=g_strdup_printf("%s    ·    %s",peer->hostname,peer->dns);
        GtkWidget *row=gtk_button_new_with_label(caption);
        g_free(caption);
        char *destination=g_strdup(peer->url);
        g_object_set_data_full(G_OBJECT(row),"url",destination,g_free);
        g_signal_connect(row,"clicked",G_CALLBACK(open_device),destination);
        append(computers,row);
        found++;
    }
    if (!found) append(computers,label("같은 Tailscale 네트워크에서 공유 중인 컴퓨터를 찾지 못했습니다."));
    gtk_widget_show_all(computers);
    g_free(list);
    return G_SOURCE_REMOVE;
}
static gpointer discover(gpointer arg) {
    (void)arg;
    Discovery *list=g_new0(Discovery,1);
    list->count=alpha_discover_peers(list->items,TR_TS_MAX_PEERS);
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
    append(box,label("다른 컴퓨터에 연결"));
    computers=gtk_box_new(GTK_ORIENTATION_VERTICAL,6);
    GtkWidget *scroll=gtk_scrolled_window_new(NULL,NULL);
    gtk_container_add(GTK_CONTAINER(scroll),computers);
    gtk_box_pack_start(GTK_BOX(box),scroll,TRUE,TRUE,0);
    append(computers,label("연결 가능한 컴퓨터를 찾고 있습니다…"));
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
    if (smoke) g_timeout_add(500,smoke_done,NULL);
    else {
        refresh(NULL);poll_status(NULL);
        g_timeout_add_seconds(8,refresh,NULL);
        g_timeout_add_seconds(2,poll_status,NULL);
    }
    gtk_main();
    return 0;
}
