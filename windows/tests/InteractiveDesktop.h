#pragma once

#include <windows.h>

namespace test_desktop {
constexpr int kUnavailable = 77;

// Only a confirmed non-interactive session zero can be classified as unavailable.
// Any Win32 query error or failure on an ordinary desktop remains a test failure.
inline bool isServiceStation() {
    DWORD session = 0;
    USEROBJECTFLAGS flags{};
    DWORD needed = 0;
    return ProcessIdToSessionId(GetCurrentProcessId(), &session) && session == 0 &&
           GetUserObjectInformationW(GetProcessWindowStation(), UOI_FLAGS, &flags,
                                     sizeof(flags), &needed) && !(flags.dwFlags & WSF_VISIBLE);
}
} // namespace test_desktop
