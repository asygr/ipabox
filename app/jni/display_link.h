// SPDX-License-Identifier: GPL-3.0-or-later

// IpaBox zero-copy display link protocol (matches gpu-host's DisplayOut packet layout
// with an isolated abstract socket name so IpaBox never collides with iDroid).
#pragma once
#include <stdint.h>

#define IPABOX_DISPLAY_LINK_NAME "ipabox-display"

enum {
  kDisplayBuffer = 0x46424449,    // 'IDBF'
  kDisplayFrame = 0x52464449,     // 'IDFR'
  kDisplayReleased = 0x4c524449,  // 'IDRL'
  kDisplayShowing = 0x48534449,   // 'IDSH'
  kDisplayRefresh = 0x52524449,   // 'IDRR'
};

enum {
  kDisplayAcquireFence = 1u << 0,
  kDisplayReleaseFences = 1u << 1,
  kDisplayReleaseFence = 1u << 0,
  kDisplayShowingHidden = 1u << 0,
};

enum { kDisplayVersion = 1 };

enum {
  kDisplayRefreshMinHz = 30,
  kDisplayRefreshMaxHz = 480,
  kDisplayRefreshPeriodMinNs = 1000000000 / kDisplayRefreshMaxHz,
  kDisplayRefreshPeriodMaxNs = 1000000000 / kDisplayRefreshMinHz,
  kDisplayFlowFrames = 6,
  kDisplayFlowRecencyNs = 50000000,   // 50 ms: drop flow quickly once scrolling stops
  kDisplayFlowSpanMaxNs = 125000000,  // 5 gaps <= 125 ms (>= 40 fps): excludes 24/30 fps video
};

struct DisplayPacket {
  uint32_t magic;
  uint32_t a, b, c, d;
};

// Converts a display refresh rate in Hz (30..480) to its period in nanoseconds, or 0 if invalid.
static inline int64_t display_refresh_period_ns(float hz) {
  if (!(hz >= (float)kDisplayRefreshMinHz && hz <= (float)kDisplayRefreshMaxHz)) return 0;
  return (int64_t)(1000000000.0 / (double)hz);
}

// True when kDisplayFlowFrames frames arrived at >= 40 fps and the newest is still recent.
// Rejects 24/30 fps video and post-scroll LTPO idle dips while catching silent 60 Hz caps.
static inline int display_frames_flowing(int64_t oldest_ns, int64_t newest_ns, int64_t now_ns) {
  return oldest_ns > 0 && newest_ns >= oldest_ns && now_ns >= newest_ns &&
         (now_ns - newest_ns) <= (int64_t)kDisplayFlowRecencyNs &&
         (newest_ns - oldest_ns) <= (int64_t)kDisplayFlowSpanMaxNs;
}

// Picks the refresh rate to report to ADPF from the active display mode, live presented rate,
// previously chosen rate, Android thermal/power-save state, and whether frames are actively
// flowing. Sub-30 Hz LTPO idle keeps an active thermal/power cap but resets uncapped state to
// mode_hz; idle downward dips keep the previous rate, while upward recovery (partial or full)
// applies immediately.
static inline float display_choose_refresh_hz(float mode_hz, float live_hz, float current_hz,
                                              int capped, int frames_flowing) {
  const int mode_ok = display_refresh_period_ns(mode_hz) > 0;
  const int live_ok = display_refresh_period_ns(live_hz) > 0;
  const int cur_capped = display_refresh_period_ns(current_hz) > 0 && current_hz < mode_hz;
  if (!mode_ok) return live_ok ? live_hz : 0.0f;
  if (live_ok && live_hz >= mode_hz) return mode_hz;
  if (!live_ok) return (capped && cur_capped) ? current_hz : mode_hz;
  if (capped || frames_flowing) return live_hz;
  if (cur_capped) return live_hz > current_hz ? live_hz : current_hz;
  return mode_hz;
}

struct DisplayRefreshState {
  int32_t display_id;
  int has_display;
  float rate_hz;
};

// Updates refresh-selection state for the active physical display. Switching displays discards
// the previous display's accepted rate and ignores stale frame-flow state so a slower external
// display never carries into a faster panel. Sets *switched to 1 when the display ID changes.
static inline float display_update_refresh_state(struct DisplayRefreshState* st, int32_t display_id,
                                                 float mode_hz, float live_hz, int capped,
                                                 int frames_flowing, int* switched) {
  const int changed = !st->has_display || st->display_id != display_id;
  if (switched) *switched = changed;
  const float prev_hz = changed ? 0.0f : st->rate_hz;
  const int flowing = changed ? 0 : frames_flowing;
  const float hz = display_choose_refresh_hz(mode_hz, live_hz, prev_hz, capped, flowing);
  if (changed) {
    st->display_id = display_id;
    st->has_display = 1;
    st->rate_hz = 0.0f;
  }
  if (display_refresh_period_ns(hz) > 0) st->rate_hz = hz;
  return hz;
}

static inline struct DisplayPacket display_make_refresh_packet(int64_t period_ns) {
  const uint64_t v = period_ns > 0 ? (uint64_t)period_ns : 0;
  struct DisplayPacket p = {
      kDisplayRefresh,
      (uint32_t)v,
      (uint32_t)(v >> 32),
      0,
      0,
  };
  return p;
}

// Parses a kDisplayRefresh packet. Returns 1 and writes *period_ns on success.
static inline int display_parse_refresh_packet(const struct DisplayPacket* p, int64_t* period_ns) {
  if (!p || p->magic != kDisplayRefresh) return 0;
  const uint64_t v = ((uint64_t)p->b << 32) | p->a;
  if (v < (uint64_t)kDisplayRefreshPeriodMinNs || v > (uint64_t)kDisplayRefreshPeriodMaxNs) return 0;
  if (period_ns) *period_ns = (int64_t)v;
  return 1;
}

// Never ask ADPF for a shorter work duration than the physical panel's refresh period allows.
static inline int64_t display_clamp_period_ns(int64_t guest_period_ns, int64_t display_period_ns) {
  if (guest_period_ns <= 0) return guest_period_ns;
  return display_period_ns > guest_period_ns ? display_period_ns : guest_period_ns;
}
