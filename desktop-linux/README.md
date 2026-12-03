# Mytop Linux development session

These Wayland sessions give the compositor and panel work in tracker #919 a native Linux desktop to develop against while `mytop-compositor` gains the protocols the panels need.

Build and install `mytop-compositor` from the
[standalone Mytop compositor repository](https://github.com/mytop-project/mytop-compositor)
to use the native entries. The session launcher finds the installed executable
on `PATH`.

## Install the session entries

From this directory, use `make install` with permission to write the target paths. It defaults to `/usr` and supports `DESTDIR` for distro packaging.

With a custom prefix such as `/opt/mytop`, set `SESSIONDIR` to a directory your display manager searches. For example, run `make install PREFIX=/opt/mytop SESSIONDIR=/usr/share/wayland-sessions`. Use absolute `BINDIR` and `DATADIR` paths. Keep whitespace out of `BINDIR` for display managers such as SDDM. The session entries use the installed launcher path and omit the staging root. [SDDM Wayland settings](https://github.com/sddm/sddm/blob/develop/data/man/sddm.conf.rst.in)

The application menu and portal service each have their own search paths.
With a custom prefix, set `APPDIR=/usr/share/applications` for the Mytop Containers
menu entry and `PORTALDIR=/usr/share/xdg-desktop-portal` for the Mytop portal settings,
or add the custom data directory to the corresponding services' search paths.
The display manager must also be able to find `mytop-compositor` on its own `PATH`
to list the native sessions.

## Plasma shell preview

When the Fedora 45 Unstable package is published, install
`mytop-plasma-session` from the Mytop desktop RPM repository to add the
preview login entry. It uses the shared native session package and Plasma
Workspace. The existing `mytop-desktop-session` package provides the
LXQt login entry.

Plasma's per-display tasks and workspace widgets require the patched
Plasma Workspace RPMs from the separate Mytop Plasma preview repository.
Use the matching patched Mobile RPMs for the mobile shell. See the
[Fedora 45 Plasma preview packaging](https://github.com/mytop-project/plasma-workspace/tree/develop/packaging/fedora45)
for the pinned source overlays and repository setup.

Select **Lavender (Preview)** in the display manager or run
`mytop-session --native-plasma` from a Linux TTY with Plasma Workspace,
Qt Wayland and the native compositor dependencies installed. The Mytop compositor starts
`plasmashell` on its own Wayland display. For a nested preview, use
`WLR_BACKENDS=wayland` from a Wayland session. The nested shell has a private
D-Bus session. The patched Plasma Workspace gives the Mytop desktop its own
panel and widget configuration while applications keep their usual settings.

The Lavender login entry and new taskbar launchers use the Lavender preview
icon. New layouts use the packaged wallpaper. The session starts without the
upstream Plasma splash and uses a Lavender-colored lock screen. The patched
shell's About page names Lavender, Onii Rainbow, and Onii Mediaworks and
credits KDE Plasma. Existing layouts keep their chosen wallpaper and launcher
settings. The greeter decides whether to render session icons.

With the matching patched Plasma Mobile RPMs installed, select **Lilac
(Preview)** in the display manager or run `mytop-session --native-lilac` from
a Linux TTY. Its login entry and About window use the packaged neutral icon.
Lilac is the Linux mobile UI in Onii Rainbow. Its stock-shell fallback
keeps a separate configuration from Lavender. The compositor supervises
Plasma Shell, so the launcher disables Plasma's own crash respawn. Press
**Super+Shift+E** to end the preview session with a current compositor.
For a preview started in a terminal, Ctrl+C in that terminal also exits.

Plasma's desktop and panels use layer shell. The stock task manager and
virtual desktop widgets expect KDE Wayland protocols. The Mytop patches
connect them to the compositor's private window and workspace interfaces.
The patched Mobile task switcher opens a window list on the current
workspace. The Mytop compositor provides session lock and desktop shortcuts.

The login automatically enables the private Wayland connection for tasks and
workspaces when the compositor supports it and the selected `plasmashell`
ships its matching `plasmashell.mytop-adapters-v1` marker. Set
`MYTOP_PLASMA_ADAPTERS=0` to disable the adapters or set it to `1` to use an
older patched build that has no marker. Stock Plasma starts on the regular
Wayland connection by default.
With the patched desktop shell, **Super+D** opens the Plasma panel menu.
If the shell cannot open a launcher, the shortcut uses Fuzzel when installed and passes the requested display.
KRunner is the fallback when Fuzzel is unavailable and the session bus is known.
**Super+Enter** opens Konsole when installed and falls back to Foot.
**Alt+Space** opens KRunner when it is installed and the compositor
supports the runner shortcut.
Volume and mute keys control the default PipeWire output when WirePlumber
and a compositor with audio shortcut support are available.

The adapter patches are based on KDE Plasma Workspace and Plasma Mobile
6.6.7. Configure the patched Workspace with
`-DMYTOP_EXT_WORKSPACE=ON` and
`-DMYTOP_WLR_PROTOCOLS_DIR=/path/to/wlr-protocols/unstable`. The first
option needs wayland-protocols 1.42 or newer. The second path must contain
`wlr-foreign-toplevel-management-unstable-v1.xml`. Use the patched
Workspace task-manager library with the patched Mobile shell. The
Mobile task button opens a window list on the current workspace when
the adapters are enabled.

The preview uses `xdg-desktop-portal-gtk` for file pickers and other
supported desktop dialogs. Screen capture and remote desktop portals are
unavailable in this preview. Windowcast's compositor-granted window sharing
uses its own integration.

## LXQt foundation

For either native compositor session, set `MYTOP_NATIVE_OUTPUT_SCALE` to a
factor from 1 to 4, such as `1.5`, before starting the session. The factor
applies to every connected display.

Install the distribution's LXQt and LXQt Wayland session packages with a supported compositor such as labwc or Sway. Select **Mytop (LXQt Wayland)** in the display manager or run `mytop-session --lxqt` from a Linux TTY. Configure labwc for stacking or Sway for tiling in LXQt Session Settings. This entry delegates compositor selection, session startup, and desktop components to upstream LXQt. Use LXQt's panel, runner, notifications and PCManFM-Qt together while evaluating the native shell.

Use LXQt's **Log Out** action to end this session. The upstream labwc and Sway configurations connect the compositor's exit to the LXQt session. [LXQt Wayland session configuration](https://github.com/lxqt/lxqt/wiki/ConfigWaylandSettings)

Select **Mytop (Native LXQt Preview)** in the display manager or run `mytop-session --native-lxqt` from a Linux TTY to launch LXQt directly on the Mytop compositor. Install the LXQt desktop packages, including its Qt platform theme and the Qt Wayland plugin, and the native compositor dependencies below. The compositor starts `lxqt-session` on its Wayland display and exits when LXQt logs out. LXQt supplies the panel, application menu and notifications in this session.

The display manager looks for `mytop-compositor` on its executable search path
before listing the native LXQt entry. The entry can appear before all session
dependencies are installed. The session itself requires `lxqt-session`,
Swaylock, QTerminal or Foot, and a compositor with desktop-session support.
If the launcher asks you to update the compositor, you can still choose
**Mytop (LXQt Wayland)** and use an upstream compositor.

Start the LXQt preview as a direct login. LXQt updates the user's D-Bus activation environment, which a nested preview would share with the parent desktop. For a nested compositor preview, use `--native`.

**Super+Enter** opens QTerminal when it is installed in the LXQt preview,
with Foot as the fallback. Open applications from the LXQt panel's application
menu. **Super+D** opens LXQt Runner, with Fuzzel as the fallback.
**Super+E** opens your home folder in the default file manager through
`xdg-open`, or in PCManFM-Qt if `xdg-open` is unavailable. The shortcut requires
an existing home directory and a compositor with `--open-home` support.
**Super+Shift+E** opens the LXQt session menu when `lxqt-leave` is installed and
the compositor supports `--session-menu`, including if the panel has exited.
If the menu is unavailable, use LXQt's **Log Out** action. Older compositor
versions may end the session immediately when you press the shortcut.

**Mytop Containers** lists the configured workloads by name and compartment
ID. With a compatible agent, the list shows a status snapshot for all
workloads and offers **Refresh workload list**. A workload whose provider
does not report its state shows **Status unavailable**. Select one to
inspect it again and request start or stop.
A VM stop requests graceful shutdown. Refresh to see when it finishes.
With a compatible agent, **Pause** is available while a container or VM
is running. **Resume** is available for paused containers and paused or
suspended VMs. The agent checks the selected runtime and
its required isolation before resuming it.
For a running libvirt VM with an available serial console, select
**Sample serial output…** to view a short, read-only sample. The action
requires an agent that supports `compartment-console [SOCKET] ID UUID`.
**Open live display (view only)…** uses the VM package's viewer when
GTK-VNC support is installed and the agent verifies the current VM
execution. It requires an enrolled VM with one VNC display.
**Open live serial output (view only)…** shows a continuous plain-text
serial feed from a running VM with a safe libvirt serial console.
**Capture display snapshot…** shows the primary display of a running or paused VM
with an agent that supports `compartment-display [SOCKET] ID UUID`.
When the installed client advertises execution checks, the menu confirms
the running VM with the service before either preview. If the VM changed
or the service cannot confirm it, refresh the workload and retry.
With an agent that supports `compartment-capabilities`, **View isolation
details** shows verified guarantees, known remaining authority, and any
requirements that are still unmet. For a stopped VM, compatible agents
also report guarantees supported by its startup configuration and known
access such as a filesystem shared directly with the host.

Install KDialog, jq, and a Mytop container agent that supports
`compartments` and the `compartment-*` lifecycle commands. Agents with
default inventory support read `mytop/compartments.json` from the user
configuration directory. Set `MYTOP_COMPARTMENTS_FILE` in the user
service to use a different absolute path or to configure an older agent.
Apply inventory changes with **Reload service inventory** when the agent
supports live reload. The service keeps its last valid inventory if a
reload fails. Older agents need a restart after the file changes.
If workloads cannot be loaded, the launcher can start the service.
Both screens can check the local inventory with a compatible agent. The check uses the desktop
environment. A path override set only in the service may select a different
file. Migrate
any existing `MYTOP_PODMAN_CONTAINER_ID` setting to a `ROOTLESS_PODMAN`
entry in that inventory. The agent configuration lives in
[mytop-containers](https://github.com/mytop-project/mytop-containers#linux-container-agent).
With a compatible agent, choose **Enroll an existing workload** to add
a rootless Podman container or libvirt session VM by its full runtime ID.
An agent with discovery support can list the available workloads for you
to select. You can also enter the full ID manually.
The desktop can restart the user service after saving the enrollment.
Choose **Remove from inventory** to remove only the selected enrollment.
The container or VM stays in its current state.

Refresh the selected workload before retrying an unconfirmed operation.
For details, run `journalctl --user -u mytop-container-agent.service`.

Install `xdg-desktop-portal-lxqt` to use the LXQt file chooser in apps that
request a portal dialog. The native LXQt preview falls back to the GTK file
chooser when the LXQt backend is absent. Install
`dbus-update-activation-environment` so the compositor can publish the direct
login's Wayland display and desktop name to D-Bus and systemd user services.

With a current `mytop-compositor` installed, the native LXQt preview starts
the LXQt panel on a private Wayland connection for window and workspace
controls. It masks LXQt's standard panel autostart entries only when the
installed compositor supports a managed panel. Older versions leave startup
to LXQt.
Set `MYTOP_NATIVE_PANEL=0` to hand panel startup back to LXQt for the native
preview. LXQt then follows its usual autostart settings.
If you already have a user override for either entry, LXQt handles panel
startup and the private controls are unavailable. The current compositor
retries a managed panel crash once, waiting until you unlock if it crashed
while the session was locked. If the panel is still missing after that, or
you closed it yourself, press **Super+Shift+P** from the unlocked desktop to
relaunch it.

The native LXQt preview still needs live validation of taskbar, workspace and
session behavior. The regular LXQt session with Labwc or Sway is the
upstream-supported path. [LXQt Wayland session documentation](https://lxqt-project.org/wiki/Wayland-Session)

## Mytop compositor preview

Set `MYTOP_NATIVE_TERMINAL` for **Super+Enter** and `MYTOP_NATIVE_LAUNCHER` for **Super+D** to use your own terminal and application launcher in a native Mytop session. Each setting takes an absolute path to an executable file. Use an executable wrapper if your program needs arguments. Clear the setting or leave it empty to restore the session default.

Set `MYTOP_NATIVE_IDLE_LOCK_SECONDS` to a positive timeout to lock automatically after inactivity. The default is `0` (automatic locking off). The timeout tracks keyboard and pointer activity, and begins again after unlocking.

Install Mako to receive desktop notifications in a direct native session. A nested preview leaves notifications with the parent desktop.

For portal dialogs such as file selection, install `xdg-desktop-portal`, its GTK backend, and `dbus-update-activation-environment`. A direct native session publishes its Wayland display to newly activated desktop services. The installed Mytop portal configuration selects the GTK backend. [XDG Desktop Portal system integration](https://flatpak.github.io/xdg-desktop-portal/docs/system-integration.html)

With `mytop-compositor`, Swaylock, Foot, and Fuzzel installed, select
**Mytop (Native Preview)** in the display manager, or run
`mytop-session --native` from a Linux TTY. The display manager shows
the entry when it can find `mytop-compositor` on its executable search path.
For a nested preview in a
Wayland session, run `WLR_BACKENDS=wayland mytop-session --native`.

Direct Mytop Env logins enable XWayland automatically when it is installed
and the compositor supports `--xwayland auto`. The session can still start
if XWayland initialization fails. Set `MYTOP_NATIVE_XWAYLAND=0` to disable
that default. To require XWayland in a native or nested session, set
`MYTOP_NATIVE_XWAYLAND=1`. For example, from a Wayland desktop, run
`WLR_BACKENDS=wayland MYTOP_NATIVE_XWAYLAND=1 mytop-session --native-plasma`.
Mytop gives apps its own X11 display. Nested Plasma publishes that display
to its private D-Bus session, alongside the native Wayland display.

| Action | Control |
| --- | --- |
| Open a terminal | **Super+Enter** |
| Open the home folder in the default file manager (requires `xdg-open`) | **Super+E** |
| Search and launch a desktop application | **Super+D** |
| Cycle through open windows | **Super+Tab** |
| Ask the focused window to close | **Super+Shift+Q** |
| Minimize the focused window | **Super+M** |
| Maximize the focused window or restore its previous size | **Super+Up** |
| Toggle fullscreen for the focused window | **Super+F** |
| Move the focused floating or maximized window to the next enabled display | **Super+Shift+Right** |
| Restore the most recently minimized window on this workspace | **Super+Shift+M** |
| Switch to workspace 1–5 | **Super+1–5** |
| Move the focused window and follow it | **Super+Shift+1–5** |
| Relaunch a panel managed by the compositor if it has exited | **Super+Shift+P** |
| Lock, or retry the locker if it has stopped | **Super+Escape** |
| End the session while unlocked | **Super+Shift+E** |

With a touchscreen, tap an application or panel control to interact with it.
The compositor keeps each contact with the surface where it began and
cancels active contacts on screen lock or workspace changes.
For a direct session with an unassigned touchscreen, set
`MYTOP_NATIVE_TOUCH_OUTPUT` to the display name, such as `eDP-1`.

Install `droidtop-agent` with its Linux `granted-windowcast` feature. The
session tries the agent on `PATH` first and checks `~/.local/bin` if that
copy is absent or lacks compositor-granted sharing. In the
session environment, set `MYTOP_WINDOWCAST_LISTEN` to a specific local IP address
and a nonzero port, such as `192.168.1.20:5500` or `[::1]:5500` for local
connections only. Set `MYTOP_WINDOWCAST_STATE` to the accessible absolute path
of the existing Windowcast host state directory. It must contain
`agent-identity.key` and `agent-trusted-clients` with at least one trusted device.
**Super+Shift+S** starts or stops
sharing video from the focused window with a trusted device. The share uses a
private Wayland connection and ends when the compositor revokes the grant.

To supply your own capture client, set `MYTOP_NATIVE_CAPTURE_CLIENT` to its
absolute executable path. This takes precedence over the bundled launcher
and the launcher list. For simultaneous shares, list one to four distinct
absolute executable paths in `${XDG_CONFIG_HOME:-$HOME/.config}/mytop/windowcast-launchers`.
Each trusted launcher must use a separate listener address and state directory.
Blank lines and lines beginning with `#` are ignored.

The preview uses Swaylock's system authentication and needs the
distribution's Swaylock PAM setup where applicable. The native compositor
starts it on a private Wayland connection. Leave Swaylock's daemonize
option off so the compositor can supervise it.

In **Lavender (Preview)**, the Plasma application menu's **Lock** action
uses the compositor's locker when the patched Workspace RPM and the
matching compositor are installed and the private shell adapters are
enabled. **Super+L** works with a compositor that supports the Plasma
shortcut. **Super+Escape** also works with older native compositor
packages. Lock and wait for the lock screen before suspending or closing
the lid. This is the default in the Fedora preview.

On a supported compositor, `MYTOP_NATIVE_LOCK_BEFORE_SLEEP=1` requests
experimental lock-before-sleep in a direct **Lavender (Preview)** login.
It requires an active local logind session and the DRM backend. Logind
can proceed when its delay expires, even if Mytop has not confirmed
a locked frame. Check the session log for degraded operation and keep
using the manual locker if the delay is unavailable.

Install Waybar with its `ext/workspaces` module to get clickable workspaces,
an **Apps** button, battery status on supported
devices, and a clock. Packages with tray support also show tray items.
The compositor starts the bundled native panel on its
own display and stops it when the session ends. Set `MYTOP_NATIVE_PANEL=0`
to start without Waybar. Click workspace **1–5** on the panel or use the
keyboard shortcuts. The taskbar shows the current workspace's windows. Click a
window to minimize or raise it. Right-click to maximize or restore its size.
Middle-click to ask the application to close it.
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
