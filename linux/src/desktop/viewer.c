#include <stdbool.h>
#include <gtk/gtk.h>
#include <webkit2/webkit2.h>
#include <gst/gst.h>
#include <string.h>
#include <unistd.h>

static gboolean valid_address(const char *url) {
    return url && g_regex_match_simple("^https://[a-zA-Z0-9-]+\\.[a-zA-Z0-9-]+\\.ts\\.net:[0-9]{1,5}$",url,0,0);
}
static gboolean within_host(WebKitWebView *web, WebKitPolicyDecision *decision,
                            WebKitPolicyDecisionType kind, gpointer data) {
    (void)web;
    if (kind == WEBKIT_POLICY_DECISION_TYPE_NAVIGATION_ACTION ||
        kind == WEBKIT_POLICY_DECISION_TYPE_NEW_WINDOW_ACTION) {
        WebKitNavigationAction *action = webkit_navigation_policy_decision_get_navigation_action(
            WEBKIT_NAVIGATION_POLICY_DECISION(decision));
        WebKitURIRequest *request = webkit_navigation_action_get_request(action);
        const char *uri = webkit_uri_request_get_uri(request);
        if (!uri || !g_str_has_prefix(uri,(const char*)data)) {
            webkit_policy_decision_ignore(decision);
            return TRUE;
        }
    }
    return FALSE;
}
static void close_view(GtkWidget *view,gpointer data) {
    (void)view; (void)data;
    gtk_main_quit();
}
static void browser(GtkWidget *button,gpointer data) {
    (void)button;
    gtk_show_uri_on_window(NULL,data,GDK_CURRENT_TIME,NULL);
}
int alpha_viewer(const char *url) {
    if (!valid_address(url) || !gtk_init_check(NULL,NULL)) return 2;
    if (!gst_init_check(NULL,NULL,NULL)) return 3;
    GstElementFactory *rtc = gst_element_factory_find("webrtcbin");
    if (!rtc) return gtk_show_uri_on_window(NULL,url,GDK_CURRENT_TIME,NULL)?0:4;
    gst_object_unref(rtc);
    GtkWidget *window=gtk_window_new(GTK_WINDOW_TOPLEVEL);
    gtk_window_set_default_size(GTK_WINDOW(window),1280,800);
    GtkWidget *bar=gtk_header_bar_new();
    gtk_header_bar_set_title(GTK_HEADER_BAR(bar),"Alpha Remote");
    gtk_header_bar_set_subtitle(GTK_HEADER_BAR(bar),url+8);
    gtk_header_bar_set_show_close_button(GTK_HEADER_BAR(bar),TRUE);
    GtkWidget *external=gtk_button_new_with_label("브라우저에서 열기");
    gtk_header_bar_pack_end(GTK_HEADER_BAR(bar),external);
    gtk_window_set_titlebar(GTK_WINDOW(window),bar);
    g_signal_connect(external,"clicked",G_CALLBACK(browser),(gpointer)url);
    WebKitWebView *web=WEBKIT_WEB_VIEW(webkit_web_view_new());
    WebKitSettings *settings=webkit_web_view_get_settings(web);
    webkit_settings_set_media_playback_requires_user_gesture(settings,FALSE);
    webkit_settings_set_enable_webrtc(settings,TRUE);
    gtk_container_add(GTK_CONTAINER(window),GTK_WIDGET(web));
    char *start=g_strconcat(url,"/",NULL);
    g_signal_connect(web,"decide-policy",G_CALLBACK(within_host),start);
    g_signal_connect(window,"destroy",G_CALLBACK(close_view),NULL);
    gtk_widget_show_all(window);
    webkit_web_view_load_uri(web,start);
    gtk_main();
    g_free(start);
    return 0;
}
bool alpha_launch_viewer(const char *url) {
    if (!valid_address(url)) return false;
    char program[4096];
    ssize_t n=readlink("/proc/self/exe",program,sizeof program-1);
    if (n<=0) return false;
    program[n]=0;
    char *args[]={program,"--viewer",(char*)url,NULL};
    return g_spawn_async(NULL,args,NULL,G_SPAWN_DEFAULT,NULL,NULL,NULL,NULL);
}
