#pragma once

#include "tr_capture.h"
#include <stdbool.h>
#include <stdint.h>

// A user-selected session on X11 or the system RemoteDesktop portal.
// Hyprland continues to use the original native capture / input implementation.
bool alpha_desktop_open(void);
bool alpha_desktop_active(void);
bool alpha_desktop_external(void);
bool alpha_desktop_x11(void);
void alpha_desktop_poll(void);
void alpha_desktop_close(void);
int alpha_desktop_list(tr_display_t *out);
void *alpha_stream(void *capture);
void *alpha_controls_new(void);
void alpha_controls_close(void *controls);
void alpha_controls_release(void *controls);
void alpha_move(void *controls, double x, double y);
void alpha_button(void *controls, uint32_t button, bool down);
void alpha_scroll(void *controls, double dx, double dy);
void alpha_key(void *controls, uint32_t key, bool down);
