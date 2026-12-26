#pragma once
#include <windows.h>
#include <string>
namespace alpha {
bool launchViewer(const std::wstring &origin);
int runViewer(HINSTANCE instance, const std::wstring &origin);
}
