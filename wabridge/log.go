package wabridge

import (
	"fmt"

	waLog "go.mau.fi/whatsmeow/util/log"
)

// eventLogger forwards whatsmeow's internal logs into the same JSON event queue
// the UI drains. gomobile does not connect Go's stdout to logcat for libraries,
// so without this a failed connection is invisible on a real phone.
type eventLogger struct {
	c      *Client
	module string
}

func (l eventLogger) Sub(module string) waLog.Logger {
	name := module
	if l.module != "" {
		name = l.module + "/" + module
	}
	return eventLogger{c: l.c, module: name}
}

func (l eventLogger) emit(level, msg string, args ...any) {
	if l.c == nil {
		return
	}
	line := msg
	if len(args) > 0 {
		line = fmt.Sprintf(msg, args...)
	}
	l.c.pushLog(level, l.module, line)
}

func (l eventLogger) Warnf(msg string, args ...any)  { l.emit("W", msg, args...) }
func (l eventLogger) Errorf(msg string, args ...any) { l.emit("E", msg, args...) }
func (l eventLogger) Infof(msg string, args ...any)  { l.emit("I", msg, args...) }
func (l eventLogger) Debugf(msg string, args ...any) {
	// Debug is very chatty (every stanza); keep it out of the event stream.
}

func (c *Client) pushLog(level, module, msg string) {
	c.logMu.Lock()
	defer c.logMu.Unlock()
	if len(c.logLines) >= 200 {
		c.logLines = c.logLines[1:]
	}
	c.logLines = append(c.logLines, level+" "+module+": "+msg)
	// A few lines also go through the event queue so the app can log them to
	// logcat while a connection is being debugged on-device.
	if level == "W" || level == "E" {
		c.push(map[string]any{"evt": "log", "level": level, "msg": module + ": " + msg})
	}
}

// Diagnostics returns the recent bridge log lines as one JSON array string.
func (c *Client) Diagnostics() (string, error) {
	c.logMu.Lock()
	defer c.logMu.Unlock()
	return marshal(c.logLines)
}
