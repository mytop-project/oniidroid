PREFIX ?= /usr
BINDIR ?= $(PREFIX)/bin
DATADIR ?= $(PREFIX)/share
SESSIONDIR ?= $(DATADIR)/wayland-sessions
APPDIR ?= $(DATADIR)/applications
PORTALDIR ?= $(DATADIR)/xdg-desktop-portal

.PHONY: install
install:
	@case "$(BINDIR)" in /*) ;; *) echo 'BINDIR must be absolute for desktop launchers.' >&2; exit 1;; esac
	@case "$(DATADIR)" in /*) ;; *) echo 'DATADIR must be absolute for session assets.' >&2; exit 1;; esac
	@case "$(SESSIONDIR)" in /*) ;; *) echo 'SESSIONDIR must be absolute for display manager entries.' >&2; exit 1;; esac
	@case "$(APPDIR)" in /*) ;; *) echo 'APPDIR must be absolute for application menu entries.' >&2; exit 1;; esac
	@case "$(PORTALDIR)" in /*) ;; *) echo 'PORTALDIR must be absolute for desktop portal settings.' >&2; exit 1;; esac
	install -d "$(DESTDIR)$(BINDIR)" "$(DESTDIR)$(DATADIR)/mytop-session" "$(DESTDIR)$(SESSIONDIR)" "$(DESTDIR)$(PORTALDIR)"
	install -m 644 mytop-portals.conf mytop-lxqt-portals.conf mytop-plasma-portals.conf "$(DESTDIR)$(PORTALDIR)/"
	install -d "$(DESTDIR)$(DATADIR)/mytop-session/lxqt-managed-panel/autostart"
	install -m 644 lxqt-managed-panel/autostart/*.desktop "$(DESTDIR)$(DATADIR)/mytop-session/lxqt-managed-panel/autostart/"
	asset_path=$$(printf '%s' "$(DATADIR)/mytop-session" | sed 's/[&|]/\\&/g'); \
		sed "s|@MYTOP_SESSION_DATADIR@|$$asset_path|g" mytop-session > "$(DESTDIR)$(BINDIR)/mytop-session"
	chmod 755 "$(DESTDIR)$(BINDIR)/mytop-session"
	install -m 755 mytop-windowcast mytop-plasma-shell mytop-plasma-launcher mytop-plasma-lock "$(DESTDIR)$(DATADIR)/mytop-session/"
	install -d "$(DESTDIR)$(APPDIR)"
	install -m 755 mytop-containers "$(DESTDIR)$(BINDIR)/mytop-containers"
	container_path=$$(printf '%s' "$(BINDIR)/mytop-containers" | sed 's/[&|]/\\&/g'); \
		sed "s|@MYTOP_CONTAINERS_EXEC@|$$container_path|g" mytop-containers.desktop > "$(DESTDIR)$(APPDIR)/mytop-containers.desktop"
	chmod 644 "$(DESTDIR)$(APPDIR)/mytop-containers.desktop"
	set -e; session_path=$$(printf '%s' "$(BINDIR)/mytop-session" | sed 's/[&|]/\\&/g'); \
	for session in mytop mytop-lxqt mytop-native mytop-native-lxqt mytop-native-plasma; do \
		sed "s|@MYTOP_SESSION_EXEC@|$$session_path|g" "$$session.desktop" > "$(DESTDIR)$(SESSIONDIR)/$$session.desktop"; \
		chmod 644 "$(DESTDIR)$(SESSIONDIR)/$$session.desktop"; \
	done
	install -D -m 644 mytop-preview.svg "$(DESTDIR)$(DATADIR)/icons/hicolor/scalable/apps/mytop-preview.svg"
	install -m 644 lavender-wallpaper.svg "$(DESTDIR)$(DATADIR)/mytop-session/"
	install -m 644 sway.conf waybar.json native-waybar.json style.css "$(DESTDIR)$(DATADIR)/mytop-session/"
