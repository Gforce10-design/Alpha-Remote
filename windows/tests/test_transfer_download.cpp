#include "TailHTTP.h"
#include "I18n.h"
#include "WinFs.h"
#include "transfer/Transfer.h"
#include "transfer/TransferInternal.h"
#include "InteractiveDesktop.h"
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

int gFailures = 0;

void check(bool cond, const char* expr, int line) {
    if (!cond) {
        std::fprintf(stderr, "FAIL line %d: %s\n", line, expr);
        ++gFailures;
    }
}

#define CHECK(expr) check((expr), #expr, __LINE__)

std::wstring makeTempDir(const wchar_t* tag) {
    std::wstring base = tv::fs::join(
        tv::fs::tempDirectory(),
        std::wstring(L"tr-dl-test-") + tag + L"-" + std::to_wstring(GetCurrentProcessId()) + L"-" +
            std::to_wstring(GetTickCount64()));
    tv::fs::createDirectories(base);
    return base;
}

bool writeAllFile(const std::wstring& path, const std::string& content) {
    HANDLE h = CreateFileW(path.c_str(), GENERIC_WRITE, 0, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (h == INVALID_HANDLE_VALUE) return false;
    DWORD written = 0;
    BOOL ok = WriteFile(h, content.data(), static_cast<DWORD>(content.size()), &written, nullptr);
    CloseHandle(h);
    return ok && written == content.size();
}

void verifyStream(const std::optional<tv::Transfer::OpenedDownload>& opened,
                  const std::string& payload, const std::string& name) {
    CHECK(opened.has_value());
    if (!opened) return;
    CHECK(opened->handle != INVALID_HANDLE_VALUE);
    CHECK(opened->name == name);
    CHECK(opened->size == payload.size());
    tv::http::Response res;
    CHECK(res.file(opened->handle, "application/octet-stream"));
    CHECK(res.fileSize == payload.size());
    CHECK(res.provider != nullptr);
    std::string streamed;
    size_t chunks = 0;
    if (res.provider) {
        CHECK(res.provider([&](const char* data, size_t len) {
            ++chunks;
            streamed.append(data, len);
            return true;
        }));
    }
    CHECK(streamed == payload);
    if (payload.size() > 65536) CHECK(chunks > 1);
}

void testOpenDownloadValidAndResponseStream(bool serviceStation, bool registeredOnly) {
    std::wstring dir = makeTempDir(L"valid");
    std::wstring filePath = tv::fs::join(dir, L"文件 café.png");
    const std::string payload = "alpharemote-download-payload-0123456789";
    CHECK(writeAllFile(filePath, payload));

    tv::Transfer transfer(dir);
    CHECK(!transfer.openDownload("").has_value());
    CHECK(!transfer.openDownload("nonexistent").has_value());

    // The actual host must deny an unattended LocalSystem session even when
    // the underlying file is readable. Never change that guard for fixtures.
    auto registered = transfer.openDownload("known");
    if (serviceStation) {
        CHECK(!registered.has_value());
        if (registered) CloseHandle(registered->handle);
    } else {
        verifyStream(registered, payload, "文件 café.png");
    }
    if (!registeredOnly) {
        // Independent of session availability, exercise the real path checks
        // and HTTP provider using only files created by this test process.
        verifyStream(tv::transfer_detail::openCheckedDownloadFile({filePath, "文件 café.png"}),
                     payload, "文件 café.png");
        const std::string name = "한글 사진 ①.png";
        const auto second = tv::fs::join(dir, tv::i18n::toWide(name));
        CHECK(tv::fs::filename(second) == L"한글 사진 ①.png");
        const auto roundTrip = tv::i18n::toUtf8(tv::fs::filename(second));
        CHECK(roundTrip == name);
        // Split a UTF-8 character across the 64 KiB file provider boundary.
        const auto bytes = std::string(65535, 'x') + "한글 café";
        CHECK(writeAllFile(second, bytes));
        verifyStream(tv::transfer_detail::openCheckedDownloadFile({second, roundTrip}), bytes, name);
    }

    tv::fs::removeAll(dir);
}

void testOpenDownloadRejectsMissingDirAndSymlink() {
    std::wstring dir = makeTempDir(L"reject");
    std::wstring target = tv::fs::join(dir, L"文件 café.png");

    tv::Transfer transfer(dir);
    // Missing file
    CHECK(!transfer.openDownload("known").has_value());
    const tv::Transfer::DownloadEntry entry{target, "文件 café.png"};
    CHECK(!tv::transfer_detail::openCheckedDownloadFile(entry).has_value());

    // Directory at registered path
    CHECK(CreateDirectoryW(target.c_str(), nullptr) != FALSE);
    CHECK(!transfer.openDownload("known").has_value());
    CHECK(!tv::transfer_detail::openCheckedDownloadFile(entry).has_value());
    CHECK(RemoveDirectoryW(target.c_str()) != FALSE);

    // Symlink at registered path (when unprivileged symlink creation is allowed)
    std::wstring realFile = tv::fs::join(dir, L"real.txt");
    CHECK(writeAllFile(realFile, "secret"));
    if (CreateSymbolicLinkW(target.c_str(), realFile.c_str(), SYMBOLIC_LINK_FLAG_ALLOW_UNPRIVILEGED_CREATE)) {
        CHECK(!transfer.openDownload("known").has_value());
        CHECK(!tv::transfer_detail::openCheckedDownloadFile(entry).has_value());
        std::printf("DIAG symlink_exercised=1\n");
        DeleteFileW(target.c_str());
    } else {
        std::printf("DIAG symlink_exercised=0\n");
    }

    // Invalid handles to TailHTTP::Response::file
    tv::http::Response res;
    CHECK(!res.file(INVALID_HANDLE_VALUE, "application/octet-stream"));
    CHECK(!res.file(static_cast<HANDLE>(nullptr), "application/octet-stream"));

    tv::fs::removeAll(dir);
}

void testParseClipboardFileLines() {
    using tv::transfer_detail::parseClipboardFileLines;

    const std::string raw =
        "C:\\Users\\lewis\\Desktop\\a.txt\r\n"
        "\n"
        "C:\\Users\\lewis\\Desktop\\文件 café.png\n"
        "bad\x01path.txt\n"
        "bad\x7Fpath.txt\n"
        "C:\\temp\\last.bin";

    auto parsed = parseClipboardFileLines(raw, 64);
    CHECK(parsed.size() == 3);
    if (parsed.size() == 3) {
        CHECK(parsed[0] == L"C:\\Users\\lewis\\Desktop\\a.txt");
        CHECK(parsed[1] == L"C:\\Users\\lewis\\Desktop\\文件 café.png");
        CHECK(parsed[2] == L"C:\\temp\\last.bin");
    }

    auto capped = parseClipboardFileLines(raw, 2);
    CHECK(capped.size() == 2);
}

void testUploadFilenameStripsBidiControlsAndPreservesUnicode() {
    std::wstring dir = makeTempDir(L"bidi");
    tv::Transfer transfer(dir);

    auto closeUpload = [](tv::Transfer::UploadFile& up) {
        if (up.handle != INVALID_HANDLE_VALUE) {
            CloseHandle(up.handle);
            up.handle = INVALID_HANDLE_VALUE;
        }
    };

    {
        tv::Transfer::UploadFile up{};
        std::string err;
        int status = 0;
        CHECK(transfer.createUploadFile("invoice_\xE2\x80\xAEgpj.exe", "downloads", up, &err, "", "", &status));
        CHECK(up.relativePath == "invoice_gpj.exe");
        closeUpload(up);
    }

    {
        tv::Transfer::UploadFile up{};
        std::string err;
        int status = 0;
        const std::string allBidi =
            "a\xD8\x9C\xE2\x80\x8E\xE2\x80\x8F"
            "\xE2\x80\xAA\xE2\x80\xAB\xE2\x80\xAC\xE2\x80\xAD\xE2\x80\xAE"
            "\xE2\x81\xA6\xE2\x81\xA7\xE2\x81\xA8\xE2\x81\xA9"
            "b.txt";
        CHECK(transfer.createUploadFile(allBidi, "downloads", up, &err, "", "", &status));
        CHECK(up.relativePath == "ab.txt");
        closeUpload(up);
    }

    {
        tv::Transfer::UploadFile up{};
        std::string err;
        int status = 0;
        CHECK(transfer.createUploadFile("测试_ملف.txt", "downloads", up, &err, "", "", &status));
        CHECK(up.relativePath == "测试_ملف.txt");
        closeUpload(up);
    }

    {
        tv::Transfer::UploadFile up{};
        std::string err;
        int status = 0;
        CHECK(transfer.createUploadFile("ignored.txt", "downloads", up, &err, "sub/invoice_\xE2\x80\xAEgpj.exe", "", &status));
        CHECK(up.relativePath == "sub/invoice_gpj.exe");
        closeUpload(up);
    }

    {
        tv::Transfer::UploadFile up{};
        std::string err;
        int status = 0;
        CHECK(!transfer.createUploadFile("ignored.txt", "downloads", up, &err, "sub/.\xE2\x80\xAE.", "", &status));
        CHECK(status == 400);
        closeUpload(up);
    }

    tv::fs::removeAll(dir);
}

} // namespace

int main(int argc, char** argv) {
    bool isSystem = false;
    if (!tv::transfer_detail::isLocalSystemProcess(isSystem)) return 1;
    const bool service = isSystem && test_desktop::isServiceStation();
    const bool registeredOnly = argc == 2 && std::strcmp(argv[1],"--registered-only") == 0;
    if (argc > 1 && !registeredOnly) return 2;
    if (registeredOnly && service) {
        std::printf("SKIP registered download: no-interactive-desktop\n");
        return test_desktop::kUnavailable;
    }
    testOpenDownloadValidAndResponseStream(service,registeredOnly);
    if (registeredOnly) {
        if (gFailures) return 1;
        std::printf("PASS registered download and HTTP stream\n");
        return 0;
    }
    testOpenDownloadRejectsMissingDirAndSymlink();
    testParseClipboardFileLines();
    testUploadFilenameStripsBidiControlsAndPreservesUnicode();
    if (gFailures > 0) {
        std::fprintf(stderr, "%d test(s) failed.\n", gFailures);
        return 1;
    }
    std::printf("DIAG unicode_streams=2\nDIAG service_denial_verified=%d\n",service);
    std::printf("PASS TransferDownload: Unicode files and HTTP stream, %s\n",
                service ? "service access denied; desktop registration not exercised" : "registered download");
    return 0;
}
