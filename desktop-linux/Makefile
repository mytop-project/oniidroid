PREFIX ?= /usr
BINDIR ?= $(PREFIX)/bin
DATADIR ?= $(PREFIX)/share
SESSIONDIR ?= $(DATADIR)/wayland-sessions

.PHONY: install
install:
	install -d "$(DESTDIR)$(BINDIR)" "$(DESTDIR)$(DATADIR)/mytop-session" "$(DESTDIR)$(SESSIONDIR)"
	sed 's|@MYTOP_SESSION_DATADIR@|$(DATADIR)/mytop-session|' mytop-session > "$(DESTDIR)$(BINDIR)/mytop-session"
	chmod 755 "$(DESTDIR)$(BINDIR)/mytop-session"
	set -e; for session in mytop mytop-lxqt; do \
		sed 's|@MYTOP_SESSION_EXEC@|$(BINDIR)/mytop-session|g' "$$session.desktop" > "$(DESTDIR)$(SESSIONDIR)/$$session.desktop"; \
		chmod 644 "$(DESTDIR)$(SESSIONDIR)/$$session.desktop"; \
	done
	install -m 644 sway.conf waybar.json native-waybar.json style.css "$(DESTDIR)$(DATADIR)/mytop-session/"
