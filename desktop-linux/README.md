# Mytop Linux development session

This Wayland session runs directly on Linux with Sway, Waybar, Fuzzel, Foot, Mako, and Sway's lock and idle tools. It gives the compositor and panel work in tracker #919 a native session to develop against while `mytop-compositor` is extracted. Sway is the current backend because the panel requires layer-shell and workspace support.

## Install and start

1. Install Sway with `swaybg`, `swaymsg`, and `swaynag`, plus Waybar, Fuzzel, Foot, Mako, Swaylock, Swayidle, and D-Bus. Use a distribution package of Sway that exposes the wlr foreign-toplevel protocol for clickable window icons. Install the editor, browser, and file manager you want to launch.
2. From this directory, use `make install` with permission to write the target paths. It defaults to `/usr` and supports `DESTDIR` for distro packaging. For screen sharing or file selection through portals, install the distribution's wlroots and GTK XDG desktop portal backends.
3. Select **Mytop (Wayland)** in the display manager. To start it from a Linux TTY instead, sign in as your regular user and run `mytop-session`. Your existing desktop stays available in the display manager.

To start directly from this checkout on a Linux TTY, use `MYTOP_SESSION_CONFIG="$PWD" sh ./mytop-session` from this directory. Launch from a regular login with a runtime directory and seat access.

## Work in the session

| Action | Control |
| --- | --- |
| Launch an editor, browser, file manager, or other desktop entry | **Apps** or **Super+D** |
| Open a terminal | **Super+Enter** |
| Switch windows | Click a panel icon or use **Super+arrow** |
| Switch workspaces | Click a workspace or use **Super+1–5** |
| Move a window to a workspace | **Super+Shift+1–5** |
| Close the focused window | **Super+Shift+Q** |
| Lock | **Super+Escape** |
| End the session | **Super+Shift+E**, then **Log out** |

Use `~/.config/mytop/sway.local.conf` for local input or monitor settings. Press **Super+Shift+R** to reload the compositor config.

Before relying on the session for development, verify login and logout on the target device. Launch the browser, editor, terminal, and file manager, switch across windows and workspaces, copy and paste between apps, then lock and unlock. Record the compositor and panel versions and any missing device functions in [tracker #919](https://github.com/mytop-project/tracker/issues/919).

Upstream references for the current backend and panel settings. [Sway configuration](https://github.com/swaywm/sway/blob/master/config.in), [Waybar configuration](https://github.com/Alexays/Waybar/blob/master/resources/config.jsonc), [Waybar taskbar module](https://github.com/Alexays/Waybar/blob/master/man/waybar-wlr-taskbar.5.scd).
