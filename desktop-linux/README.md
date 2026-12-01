# Mytop Linux development session

These Wayland sessions give the compositor and panel work in tracker #919 a native Linux desktop to develop against while `mytop-compositor` gains the protocols the panels need.

## Install the session entries

From this directory, use `make install` with permission to write the target paths. It defaults to `/usr` and supports `DESTDIR` for distro packaging.

With a custom prefix such as `/opt/mytop`, set `SESSIONDIR` to a directory your display manager searches. For example, run `make install PREFIX=/opt/mytop SESSIONDIR=/usr/share/wayland-sessions`. Use an absolute `BINDIR` without whitespace for display managers such as SDDM. The session entries use the installed launcher path and omit the staging root. [SDDM Wayland settings](https://github.com/sddm/sddm/blob/develop/data/man/sddm.conf.rst.in)

## LXQt foundation

Install the distribution's LXQt and LXQt Wayland session packages with a supported compositor such as labwc or Sway. Select **Mytop (LXQt Wayland)** in the display manager or run `mytop-session --lxqt` from a Linux TTY. Configure labwc for stacking or Sway for tiling in LXQt Session Settings. This entry delegates compositor selection, session startup, and desktop components to upstream LXQt. Use LXQt's panel, runner, notifications and PCManFM-Qt together while evaluating the native shell.

Use LXQt's **Log Out** action to end this session. The upstream labwc and Sway configurations connect the compositor's exit to the LXQt session. [LXQt Wayland session configuration](https://github.com/lxqt/lxqt/wiki/ConfigWaylandSettings)

For the custom compositor, LXQt lists layer shell and wlr foreign toplevel management as the panel and taskbar baseline. Workspace switching and logout are separate acceptance checks. Keep the LXQt shell path free of any dependency on Compose. [Upstream Wayland session](https://github.com/lxqt/lxqt-wayland-session) · [LXQt compositor support](https://github.com/lxqt/lxqt/wiki/Wayland-Session)

## Mytop compositor preview

Install Mako to receive desktop notifications in a direct native session. A nested preview leaves notifications with the parent desktop.

With `mytop-compositor`, Swaylock, Foot, and Fuzzel installed, select
**Mytop (Native Preview)** in the display manager, or run
`mytop-session --native` from a Linux TTY. The display manager shows
the entry when it can find `mytop-compositor` on its executable search path.
For a nested preview in a
Wayland session, run `WLR_BACKENDS=wayland mytop-session --native`.

| Action | Control |
| --- | --- |
| Open a terminal | **Super+Enter** |
| Search and launch a desktop application | **Super+D** |
| Cycle through open windows | **Super+Tab** |
| Ask the focused window to close | **Super+Shift+Q** |
| Minimize the focused window | **Super+M** |
| Restore the most recently minimized window on this workspace | **Super+Shift+M** |
| Switch to workspace 1–5 | **Super+1–5** |
| Move the focused window and follow it | **Super+Shift+1–5** |
| Relaunch the configured Waybar panel if it has exited | **Super+Shift+P** |
| Lock, or retry the locker if it has stopped | **Super+Escape** |
| End the session while unlocked | **Super+Shift+E** |

The preview uses Swaylock's system authentication and needs the
distribution's Swaylock PAM setup where applicable. The native compositor
starts it on a private Wayland connection. Leave Swaylock's daemonize
option off so the compositor can supervise it.

Install Waybar with its `ext/workspaces` module to get clickable workspaces,
an **Apps** button, battery status on supported
devices, and a clock. Packages with tray support also show tray items.
The compositor starts the bundled native panel on its
own display and stops it when the session ends. Set `MYTOP_NATIVE_PANEL=0`
to start without Waybar. Click workspace **1–5** on the panel or use the
keyboard shortcuts. The taskbar shows the current workspace's windows.
Click a window icon to activate or restore it, or click the active
window's icon to minimize it.
Tray items use the session D-Bus connection and may come from the parent
desktop in a nested session. Runtime verification remains pending.

## Sway and Waybar

1. Install Sway with `swaybg`, `swaymsg`, and `swaynag`, plus Waybar, Fuzzel, Foot, Mako, Swaylock, Swayidle, and D-Bus. Use a distribution package of Sway that exposes the wlr foreign-toplevel protocol for clickable window icons. Install the editor, browser, and file manager you want to launch.
2. For screen sharing or file selection through portals, install the distribution's wlroots and GTK XDG desktop portal backends.
3. Select **Mytop (Wayland)** in the display manager. To start it from a Linux TTY instead, sign in as your regular user and run `mytop-session`.

To start directly from this checkout on a Linux TTY, use `MYTOP_SESSION_CONFIG="$PWD" sh ./mytop-session` from this directory. Launch from a regular login with a runtime directory and seat access.

The Sway session reuses the login's D-Bus session, including the standard user bus socket when the shell has no bus address in its environment. If there is no user bus, Mytop starts one for the lifetime of the session.

### Sway session shortcuts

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

Use `$XDG_CONFIG_HOME/mytop/sway.local.conf` for local input or monitor settings. The default is `~/.config/mytop/sway.local.conf`. Press **Super+Shift+R** to reload the compositor config.

Before relying on the session for development, verify login and logout on the target device. Launch the browser, editor, terminal, and file manager, switch across windows and workspaces, copy and paste between apps, then lock and unlock. Record the compositor and panel versions and any missing device functions in [tracker #919](https://github.com/mytop-project/tracker/issues/919).

Upstream references for the current backend and panel settings. [Sway configuration](https://github.com/swaywm/sway/blob/master/config.in), [Waybar configuration](https://github.com/Alexays/Waybar/blob/master/resources/config.jsonc), [Waybar taskbar module](https://github.com/Alexays/Waybar/blob/master/man/waybar-wlr-taskbar.5.scd).
