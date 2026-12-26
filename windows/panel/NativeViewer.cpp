#include <winsock2.h>
#include "NativeViewer.h"
#include "AlphaPresence.h"
#include <shlobj.h>
#include <shellapi.h>
#include <wrl/client.h>
#include <string>
#ifdef ALPHA_WEBVIEW
#include <WebView2.h>
#endif

namespace alpha {
static bool validOrigin(const std::wstring &origin) {
    if (!origin.starts_with(L"https://") || origin.size() > 155) return false;
    for (wchar_t c : origin) if (c>127 || c<33) return false;
    std::string authority(origin.begin()+8,origin.end());
    return alpha_authority_valid(authority.c_str());
}

bool launchViewer(const std::wstring &origin) {
#ifdef ALPHA_WEBVIEW
    if (!validOrigin(origin)) return false;
    wchar_t program[32768] = {};
    DWORD len=GetModuleFileNameW(nullptr,program,32768);
    if (!len || len>=32768) return false;
    const auto args=L"--viewer "+origin;
    return reinterpret_cast<INT_PTR>(ShellExecuteW(nullptr,L"open",program,args.c_str(),nullptr,SW_SHOWNORMAL))>32;
#else
    (void)origin;
    return false;
#endif
}

#ifdef ALPHA_WEBVIEW
using Microsoft::WRL::ComPtr;
namespace {
HWND viewWindow;
ComPtr<ICoreWebView2Controller> controller;
std::wstring destination;
void fit() {
    if (!controller) return;
    RECT bounds{};
    GetClientRect(viewWindow,&bounds);
    controller->put_Bounds(bounds);
}
void unavailable() {
    if (!IsWindow(viewWindow)) return;
    if (MessageBoxW(viewWindow,L"WebView2를 시작할 수 없습니다. 기본 브라우저에서 연결할까요?",
            L"Alpha Remote",MB_YESNO|MB_ICONINFORMATION)==IDYES) {
        ShellExecuteW(viewWindow,L"open",destination.c_str(),nullptr,nullptr,SW_SHOWNORMAL);
    }
    DestroyWindow(viewWindow);
}
LRESULT CALLBACK handler(HWND window,UINT msg,WPARAM wp,LPARAM lp) {
    switch(msg) {
    case WM_SIZE: fit(); return 0;
    case WM_SETFOCUS: if (controller) controller->MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC); return 0;
    case WM_DESTROY:
        if (controller) { controller->Close(); controller.Reset(); }
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(window,msg,wp,lp);
}

template<class Interface, class A, class B>
class Callback final : public Interface {
    LONG references = 1;
    IID iid{};
    HRESULT (*call)(A,B);
public:
    Callback(const wchar_t *name,HRESULT (*fn)(A,B)):call(fn) { IIDFromString(name,&iid); }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id,void **out) override {
        if (!out) return E_POINTER;
        if (id!=IID_IUnknown && id!=iid) { *out=nullptr;return E_NOINTERFACE; }
        *out=static_cast<Interface*>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return (ULONG)InterlockedIncrement(&references); }
    ULONG STDMETHODCALLTYPE Release() override {
        LONG left=InterlockedDecrement(&references);
        if (!left) delete this;
        return (ULONG)left;
    }
    HRESULT STDMETHODCALLTYPE Invoke(A a,B b) override { return call(a,b); }
};

template<class I,class A,class B>
ComPtr<I> callback(const wchar_t *iid,HRESULT (*fn)(A,B)) {
    ComPtr<I> value;
    value.Attach(new Callback<I,A,B>(iid,fn));
    return value;
}
HRESULT navigating(ICoreWebView2 *,ICoreWebView2NavigationStartingEventArgs *event) {
    LPWSTR uri=nullptr;
    event->get_Uri(&uri);
    if (!uri || !std::wstring_view(uri).starts_with(destination+L"/")) event->put_Cancel(TRUE);
    CoTaskMemFree(uri);
    return S_OK;
}
HRESULT newWindow(ICoreWebView2 *web,ICoreWebView2NewWindowRequestedEventArgs *event) {
    event->put_Handled(TRUE);
    LPWSTR uri=nullptr;
    event->get_Uri(&uri);
    if (uri && std::wstring_view(uri).starts_with(destination+L"/")) web->Navigate(uri);
    CoTaskMemFree(uri);
    return S_OK;
}
HRESULT attach(HRESULT status,ICoreWebView2Controller *ctl) {
    if (!IsWindow(viewWindow)) return S_OK;
    if (FAILED(status) || !ctl) { unavailable(); return S_OK; }
    controller=ctl;
    ComPtr<ICoreWebView2> web;
    if (FAILED(ctl->get_CoreWebView2(&web)) || !web) { unavailable(); return S_OK; }
    ComPtr<ICoreWebView2Settings> settings;
    web->get_Settings(&settings);
    if (settings) {
        settings->put_AreDefaultContextMenusEnabled(FALSE);
        settings->put_IsStatusBarEnabled(FALSE);
        ComPtr<ICoreWebView2Settings3> keys;
        IID iid{};
        IIDFromString(L"{fdb5ab74-af33-4854-84f0-0a631deb5eba}",&iid);
        if (SUCCEEDED(settings->QueryInterface(iid,reinterpret_cast<void**>(keys.GetAddressOf()))))
            keys->put_AreBrowserAcceleratorKeysEnabled(FALSE);
    }
    EventRegistrationToken token{};
    auto navigation=callback<ICoreWebView2NavigationStartingEventHandler>(
        L"{9adbe429-f36d-432b-9ddc-f8881fbd76e3}",navigating);
    auto popup=callback<ICoreWebView2NewWindowRequestedEventHandler>(
        L"{d4c185fe-c81c-4989-97af-2d3fa7ab5651}",newWindow);
    if (FAILED(web->add_NavigationStarting(navigation.Get(),&token)) ||
        FAILED(web->add_NewWindowRequested(popup.Get(),&token))) { unavailable(); return S_OK; }
    fit();
    ctl->put_IsVisible(TRUE);
    web->Navigate((destination+L"/").c_str());
    return S_OK;
}
HRESULT environment(HRESULT status,ICoreWebView2Environment *env) {
    if (!IsWindow(viewWindow)) return S_OK;
    auto done=callback<ICoreWebView2CreateCoreWebView2ControllerCompletedHandler>(
        L"{6c4819f3-c9b7-4260-8127-c9f5bde7f68c}",attach);
    if (FAILED(status) || !env || FAILED(env->CreateCoreWebView2Controller(viewWindow,done.Get()))) unavailable();
    return S_OK;
}
}
#endif

int runViewer(HINSTANCE instance,const std::wstring &origin) {
    if (!validOrigin(origin)) return 2;
#ifdef ALPHA_WEBVIEW
    if (FAILED(CoInitializeEx(nullptr,COINIT_APARTMENTTHREADED))) return 3;
    destination=origin;
    WNDCLASSW wc{};
    wc.lpszClassName=L"AlphaRemote.Viewer";
    wc.lpfnWndProc=handler;
    wc.hInstance=instance;
    wc.hIcon=LoadIconW(instance,MAKEINTRESOURCEW(101));
    wc.hCursor=LoadCursorW(nullptr,IDC_ARROW);
    wc.hbrBackground=(HBRUSH)GetStockObject(BLACK_BRUSH);
    RegisterClassW(&wc);
    std::wstring title=L"Alpha Remote  ·  "+origin.substr(8);
    viewWindow=CreateWindowW(wc.lpszClassName,title.c_str(),WS_OVERLAPPEDWINDOW|WS_VISIBLE,
        CW_USEDEFAULT,CW_USEDEFAULT,1280,800,nullptr,nullptr,instance,nullptr);
    if (!viewWindow) { CoUninitialize(); return 4; }
    HMODULE loader=LoadLibraryExW(L"WebView2Loader.dll",nullptr,LOAD_LIBRARY_SEARCH_APPLICATION_DIR|LOAD_LIBRARY_SEARCH_SYSTEM32);
    using Create=decltype(&CreateCoreWebView2EnvironmentWithOptions);
    auto create=loader ? reinterpret_cast<Create>(GetProcAddress(loader,"CreateCoreWebView2EnvironmentWithOptions")) : nullptr;
    auto ready=callback<ICoreWebView2CreateCoreWebView2EnvironmentCompletedHandler>(
        L"{4e8a3389-c9d8-4bd2-b6b5-124fee6cc14d}",environment);
    PWSTR folder=nullptr;
    if (SUCCEEDED(SHGetKnownFolderPath(FOLDERID_LocalAppData,0,nullptr,&folder)) && create) {
        const std::wstring data=std::wstring(folder)+L"\\AlphaRemote\\WebView";
        if (FAILED(create(nullptr,data.c_str(),nullptr,ready.Get()))) unavailable();
    } else unavailable();
    CoTaskMemFree(folder);
    MSG msg{};
    while (GetMessageW(&msg,nullptr,0,0)>0) { TranslateMessage(&msg); DispatchMessageW(&msg); }
    ready.Reset();
    CoUninitialize();
    return 0;
#else
    (void)instance;
    return reinterpret_cast<INT_PTR>(ShellExecuteW(nullptr,L"open",origin.c_str(),nullptr,nullptr,SW_SHOWNORMAL))>32?0:1;
#endif
}
}
