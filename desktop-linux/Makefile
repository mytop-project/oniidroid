PREFIX ?= /usr
BINDIR ?= $(PREFIX)/bin
DATADIR ?= $(PREFIX)/share

.PHONY: install
install:
	install -d "$(DESTDIR)$(BINDIR)" "$(DESTDIR)$(DATADIR)/mytop-session" "$(DESTDIR)$(DATADIR)/wayland-sessions"
	sed 's|@MYTOP_SESSION_DATADIR@|$(DATADIR)/mytop-session|' mytop-session > "$(DESTDIR)$(BINDIR)/mytop-session"
	chmod 755 "$(DESTDIR)$(BINDIR)/mytop-session"
	install -m 644 mytop.desktop "$(DESTDIR)$(DATADIR)/wayland-sessions/mytop.desktop"
	install -m 644 sway.conf waybar.json style.css "$(DESTDIR)$(DATADIR)/mytop-session/"
