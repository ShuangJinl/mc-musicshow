#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <winrt/Windows.Foundation.h>
#include <winrt/Windows.Foundation.Collections.h>
#include <winrt/Windows.Media.Control.h>

#include <chrono>
#include <mutex>
#include <sstream>
#include <string>

using namespace winrt;
using namespace Windows::Media::Control;

static std::once_flag g_apartmentOnce;

static void initApartment() {
	std::call_once(g_apartmentOnce, [] {
		winrt::init_apartment(winrt::apartment_type::multi_threaded);
	});
}

static std::string utf8(winrt::hstring const& value) {
	return winrt::to_string(value);
}

static int64_t toMillis(Windows::Foundation::TimeSpan span) {
	return std::chrono::duration_cast<std::chrono::milliseconds>(span).count();
}

static void appendSession(std::ostringstream& out, GlobalSystemMediaTransportControlsSession const& session, bool current) {
	std::string title = "(unknown title)";
	std::string artist = "(unknown artist)";
	try {
		auto props = session.TryGetMediaPropertiesAsync().get();
		auto t = utf8(props.Title());
		auto a = utf8(props.Artist());
		if (!t.empty()) {
			title = t;
		}
		if (!a.empty()) {
			artist = a;
		}
	} catch (...) {
		title = "(failed to read media properties)";
	}

	int64_t positionMs = -1;
	try {
		positionMs = toMillis(session.GetTimelineProperties().Position());
	} catch (...) {
	}

	int playing = 0;
	try {
		playing = session.GetPlaybackInfo().PlaybackStatus()
			== GlobalSystemMediaTransportControlsSessionPlaybackStatus::Playing
			? 1
			: 0;
	} catch (...) {
	}

	std::string aumid = "";
	try {
		aumid = utf8(session.SourceAppUserModelId());
	} catch (...) {
	}

	out << (current ? "CURRENT" : "SESSION")
		<< '\t' << title
		<< '\t' << artist
		<< '\t' << positionMs
		<< '\t' << playing
		<< '\t' << aumid
		<< '\n';
}

extern "C" __declspec(dllexport) int lyricsync_smtc_dump(char* out, int outCap) {
	if (out == nullptr || outCap <= 1) {
		return -1;
	}
	out[0] = '\0';

	try {
		initApartment();
		auto manager = GlobalSystemMediaTransportControlsSessionManager::RequestAsync().get();
		auto sessions = manager.GetSessions();
		auto current = manager.GetCurrentSession();

		std::ostringstream body;
		int count = 0;
		uint32_t size = sessions.Size();
		for (uint32_t i = 0; i < size; i++) {
			auto session = sessions.GetAt(i);
			bool isCurrent = false;
			if (current) {
				try {
					isCurrent = session.SourceAppUserModelId() == current.SourceAppUserModelId();
				} catch (...) {
				}
			}
			appendSession(body, session, isCurrent);
			count++;
		}

		if (count == 0 && current) {
			appendSession(body, current, true);
			count = 1;
		}

		std::string text = body.str();
		if (text.empty()) {
			text = "NO_SESSION\t\t\t-1\t0\t\n";
		}
		int n = static_cast<int>(text.size());
		if (n >= outCap) {
			n = outCap - 1;
		}
		memcpy(out, text.data(), static_cast<size_t>(n));
		out[n] = '\0';
		return count;
	} catch (...) {
		const char* err = "ERROR\tWinRT SMTC call failed\t\t-1\t0\t\n";
		int n = static_cast<int>(strlen(err));
		if (n >= outCap) {
			n = outCap - 1;
		}
		memcpy(out, err, static_cast<size_t>(n));
		out[n] = '\0';
		return -1;
	}
}
