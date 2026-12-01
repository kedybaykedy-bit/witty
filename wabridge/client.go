package wabridge

import (
	"context"
	"errors"
	"fmt"
	"os"
	"strings"
	"path/filepath"
	"sync"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/types"
)

// Client is the gomobile-facing wrapper around a whatsmeow client.
//
// The JNI surface is deliberately boring: strings, numbers, booleans and
// errors. Events travel to Kotlin as JSON on a bounded queue that the UI
// drains with NextEvent. That keeps the bridge stable across whatsmeow
// upgrades (which change Go types constantly) and avoids cross-thread JNI
// callbacks into Kotlin.
type Client struct {
	mu       sync.Mutex
	cli      *whatsmeow.Client
	storeDir string
	mediaDir string

	events chan string

	logMu    sync.Mutex
	logLines []string

	qrMu   sync.Mutex
	qrCh   <-chan whatsmeow.QRChannelItem
	lastQR string
	pairCh chan string

	closed bool
}

// NewClient prepares the on-disk session store. storeDir holds the Signal
// session state (must survive restarts); mediaDir is where attachments land.
func NewClient(storeDir, mediaDir string) (*Client, error) {
	for _, dir := range []string{storeDir, mediaDir} {
		if err := os.MkdirAll(dir, 0o700); err != nil {
			return nil, fmt.Errorf("mkdir %s: %w", dir, err)
		}
	}
	container, err := openStore(storeDir)
	if err != nil {
		return nil, fmt.Errorf("open store: %w", err)
	}
	device, err := container.GetFirstDevice(context.Background())
	if err != nil {
		return nil, fmt.Errorf("get device: %w", err)
	}
	c := &Client{
		storeDir: storeDir,
		mediaDir: mediaDir,
		events:   make(chan string, 512),
	}
	// gomobile forwards stdout to logcat (tag "GoLog"), so whatsmeow's own
	// connection/decrypt logs become debuggable on a real device.
	c.cli = whatsmeow.NewClient(device, &eventLogger{c: c, module: "wa"})
	c.cli.EnableAutoReconnect = true
	c.cli.InitialAutoReconnect = true
	c.cli.AutomaticMessageRerequestFromPhone = true
	c.cli.UseRetryMessageStore = false
	// Emit app-state events even for a full snapshot, otherwise a read marker
	// that was already stored would never reach the UI.
	c.cli.EmitAppStateEventsOnFullSync = true
	c.cli.AddEventHandler(c.onEvent)
	return c, nil
}

// Connect opens the websocket. If the session is not paired yet, QR events
// start flowing through NextEvent immediately.
func (c *Client) Connect() error {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cli == nil || c.closed {
		return errors.New("client closed")
	}
	if c.cli.IsConnected() {
		return nil
	}
	// IsLoggedIn() only becomes true after a successful connection, so it is
	// the wrong thing to gate QR setup on: a restarted app with a valid session
	// would try to create a QR channel and fail with "there's no user ID".
	// The store's ID is the durable "already paired" signal.
	if c.cli.Store == nil || c.cli.Store.ID == nil {
		if err := c.prepareQR(); err != nil {
			return err
		}
	}
	err := c.cli.Connect()
	if err != nil {
		c.pushLog("E", "client", "connect: "+err.Error())
		c.push(map[string]any{"evt": "connect_error", "err": err.Error()})
	}
	return err
}

func (c *Client) prepareQR() error {
	c.qrMu.Lock()
	defer c.qrMu.Unlock()
	if c.qrCh != nil {
		return nil
	}
	ch, err := c.cli.GetQRChannel(context.Background())
	if err != nil {
		return err
	}
	c.qrCh = ch
	c.pairCh = make(chan string, 4)
	go func(ch <-chan whatsmeow.QRChannelItem) {
		for item := range ch {
			switch item.Event {
			case "code":
				c.qrMu.Lock()
				c.lastQR = item.Code
				c.qrMu.Unlock()
				c.push(map[string]any{"evt": "qr", "code": item.Code})
			case "success":
				c.push(map[string]any{"evt": "pair_success"})
			case "timeout":
				c.push(map[string]any{"evt": "qr_timeout"})
			default:
				c.push(map[string]any{"evt": "qr_error", "code": string(item.Event), "err": errorString(item.Error)})
			}
		}
		c.push(map[string]any{"evt": "qr_closed"})
	}(ch)
	return nil
}

// PairPhone links this device using the 8 character code flow instead of a QR
// scan. Returns the code to display; the phone types it in Settings > Linked
// devices > Link with phone number.
func (c *Client) PairPhone(phone, displayName string) (string, error) {
	c.mu.Lock()
	cli := c.cli
	c.mu.Unlock()
	if cli == nil {
		return "", errors.New("client is nil")
	}
	if !cli.IsConnected() {
		return "", errors.New("not connected yet, call Connect first")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	code, err := cli.PairPhone(ctx, phone, true, whatsmeow.PairClientChrome, displayName)
	if err != nil {
		return "", err
	}
	return code, nil
}

func (c *Client) Disconnect() {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cli != nil {
		c.cli.Disconnect()
	}
}

func (c *Client) Logout() error {
	c.mu.Lock()
	cli := c.cli
	c.mu.Unlock()
	if cli == nil {
		return errors.New("client is nil")
	}
	return cli.Logout(context.Background())
}

// Close tears down the session; the store stays on disk.
func (c *Client) Close() {
	c.mu.Lock()
	c.closed = true
	cli := c.cli
	c.mu.Unlock()
	if cli != nil {
		cli.Disconnect()
	}
}

func (c *Client) IsLoggedIn() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.cli != nil && c.cli.IsLoggedIn()
}

func (c *Client) IsConnected() bool {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.cli != nil && c.cli.IsConnected()
}

func (c *Client) OwnJID() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cli == nil || c.cli.Store == nil || c.cli.Store.ID == nil {
		return ""
	}
	// Device-qualified form (905xx:12@s.whatsapp.net) never matches the chat
	// JIDs we store, so hand out the bare user JID.
	return c.cli.Store.ID.ToNonAD().String()
}

func (c *Client) OwnPushName() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cli == nil || c.cli.Store == nil {
		return ""
	}
	return c.cli.Store.PushName
}

// ResolveLID asks the whatsmeow store for the phone-number twin of a LID JID.
// The mapping is filled from history sync and message metadata.
func (c *Client) ResolveLID(jid string) (string, error) {
	cli := c.cliRef()
	if cli == nil || cli.Store == nil || cli.Store.LIDs == nil {
		return "", errors.New("lid store unavailable")
	}
	parsed, err := types.ParseJID(jid)
	if err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
	defer cancel()
	pn, err := cli.Store.LIDs.GetPNForLID(ctx, parsed.ToNonAD())
	if err != nil {
		return "", err
	}
	if pn.IsEmpty() {
		return "", errors.New("no mapping")
	}
	return pn.ToNonAD().String(), nil
}

// LIDMapFor resolves LID addresses for the given phone-number JIDs. Used when
// the local LID store has no mapping yet: the usync response carries the LID of
// every queried user, which is enough to merge split conversations.
func (c *Client) LIDMapFor(pnsCSV string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jids := make([]types.JID, 0, 32)
	for _, raw := range strings.Split(pnsCSV, ",") {
		raw = strings.TrimSpace(raw)
		if raw == "" {
			continue
		}
		if j, err := types.ParseJID(raw); err == nil {
			jids = append(jids, j.ToNonAD())
		}
	}
	if len(jids) == 0 {
		return "[]", nil
	}
	infos, err := cli.GetUserInfo(ctx, jids)
	if err != nil {
		return "", err
	}
	type pair struct {
		PN  string `json:"pn"`
		LID string `json:"lid"`
	}
	out := make([]pair, 0, len(infos))
	for jid, info := range infos {
		if info.LID.IsEmpty() {
			continue
		}
		out = append(out, pair{PN: jid.ToNonAD().String(), LID: info.LID.ToNonAD().String()})
	}
	return marshal(out)
}

// RequestChatHistory asks the primary phone for the newest messages of one
// chat. The reply is a regular history sync whose chat metadata carries the
// phone's current unread count, which is how read state made on the phone
// reaches this device.
func (c *Client) RequestChatHistory(chat, msgID string, fromMe bool, tsMillis int64, count int) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := types.ParseJID(chat)
	if err != nil {
		return err
	}
	if count <= 0 {
		count = 1
	}
	info := &types.MessageInfo{
		ID:            types.MessageID(msgID),
		MessageSource: types.MessageSource{Chat: jid, IsFromMe: fromMe},
		Timestamp:     time.UnixMilli(tsMillis),
	}
	msg := cli.BuildHistorySyncRequest(info, count)
	_, err = cli.SendPeerMessage(ctx, msg)
	return err
}

func (c *Client) OwnLID() string {
	c.mu.Lock()
	defer c.mu.Unlock()
	if c.cli == nil || c.cli.Store == nil {
		return ""
	}
	return c.cli.Store.LID.String()
}

// NextEvent blocks up to timeoutMs waiting for the next JSON event. An empty
// string with a nil error means "nothing happened", not "stream closed".
func (c *Client) NextEvent(timeoutMS int) (string, error) {
	if timeoutMS <= 0 {
		timeoutMS = 1000
	}
	select {
	case ev, ok := <-c.events:
		if !ok {
			return "", errors.New("event stream closed")
		}
		return ev, nil
	case <-time.After(time.Duration(timeoutMS) * time.Millisecond):
		return "", nil
	}
}

func (c *Client) push(v any) {
	b, err := marshal(v)
	if err != nil {
		return
	}
	select {
	case c.events <- b:
	default:
		// Consumer is far behind. Dropping is better than deadlocking the
		// whatsmeow dispatcher, but we surface it so the UI can resync.
		select {
		case c.events <- `{"evt":"overflow"}`:
		default:
		}
	}
}

func (c *Client) pushRaw(s string) {
	select {
	case c.events <- s:
	default:
	}
}

func (c *Client) cliRef() *whatsmeow.Client {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.cli
}

func (c *Client) mediaPath(name string) string {
	return filepath.Join(c.mediaDir, name)
}

func errorString(err error) string {
	if err == nil {
		return ""
	}
	return err.Error()
}

// jidKind classifies a chat JID for the UI without leaking whatsmeow types.
func jidKind(j types.JID) string {
	switch {
	case j.Server == types.GroupServer:
		return "group"
	case j.Server == types.BroadcastServer && j.User == "status":
		return "status"
	case j.Server == types.BroadcastServer:
		return "broadcast"
	case j.Server == types.NewsletterServer:
		return "newsletter"
	default:
		return "dm"
	}
}
