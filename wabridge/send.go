package wabridge

import (
	"context"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/appstate"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

const sendTimeout = 90 * time.Second

func (c *Client) ctx() (*whatsmeow.Client, context.Context, context.CancelFunc, error) {
	cli := c.cliRef()
	if cli == nil {
		return nil, nil, nil, errors.New("client not ready")
	}
	if !cli.IsConnected() {
		return nil, nil, nil, errors.New("not connected")
	}
	ctx, cancel := context.WithTimeout(context.Background(), sendTimeout)
	return cli, ctx, cancel, nil
}

func parseJID(s string) (types.JID, error) {
	return types.ParseJID(strings.TrimSpace(s))
}

func quoteCtx(replyTo, replySender string) *waE2E.ContextInfo {
	if replyTo == "" {
		return nil
	}
	ci := &waE2E.ContextInfo{StanzaID: proto.String(replyTo)}
	if replySender != "" {
		ci.Participant = proto.String(replySender)
	}
	return ci
}

// SendText sends a plain text message and returns the message ID so the UI can
// insert it optimistically with the right identity.
func (c *Client) SendText(chat, text, replyTo, replySender string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return "", err
	}
	var msg *waE2E.Message
	if ci := quoteCtx(replyTo, replySender); ci != nil {
		msg = &waE2E.Message{ExtendedTextMessage: &waE2E.ExtendedTextMessage{
			Text:        proto.String(text),
			ContextInfo: ci,
		}}
	} else {
		msg = &waE2E.Message{Conversation: proto.String(text)}
	}
	id := cli.GenerateMessageID()
	_, err = cli.SendMessage(ctx, jid, msg, whatsmeow.SendRequestExtra{ID: types.MessageID(id)})
	if err != nil {
		return "", err
	}
	return id, nil
}

// SendMedia uploads a local file and sends it as image/video/gif/audio/voice/
// document/sticker.
func (c *Client) SendMedia(chat, path, kind, caption, filename string, seconds int, replyTo, replySender string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return "", err
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	if len(data) == 0 {
		return "", errors.New("empty file")
	}
	if filename == "" {
		filename = filepath.Base(path)
	}
	mime := guessMime(filename, kind)

	msg, err := buildMediaMessage(ctx, cli, data, kind, caption, filename, mime, int32(seconds))
	if err != nil {
		return "", err
	}
	if ci := quoteCtx(replyTo, replySender); ci != nil {
		attachContext(msg, ci)
	}
	id := cli.GenerateMessageID()
	_, err = cli.SendMessage(ctx, jid, msg, whatsmeow.SendRequestExtra{ID: types.MessageID(id)})
	if err != nil {
		return "", err
	}
	return id, nil
}

func attachContext(msg *waE2E.Message, ci *waE2E.ContextInfo) {
	switch {
	case msg.GetExtendedTextMessage() != nil:
		msg.ExtendedTextMessage.ContextInfo = ci
	case msg.GetImageMessage() != nil:
		msg.ImageMessage.ContextInfo = ci
	case msg.GetVideoMessage() != nil:
		msg.VideoMessage.ContextInfo = ci
	case msg.GetAudioMessage() != nil:
		msg.AudioMessage.ContextInfo = ci
	case msg.GetDocumentMessage() != nil:
		msg.DocumentMessage.ContextInfo = ci
	case msg.GetStickerMessage() != nil:
		msg.StickerMessage.ContextInfo = ci
	}
}

func buildMediaMessage(ctx context.Context, cli *whatsmeow.Client, data []byte, kind, caption, filename, mime string, seconds int32) (*waE2E.Message, error) {
	mediaType := whatsmeow.MediaDocument
	switch kind {
	case "image":
		mediaType = whatsmeow.MediaImage
	case "video", "gif":
		mediaType = whatsmeow.MediaVideo
	case "audio", "voice":
		mediaType = whatsmeow.MediaAudio
	case "sticker":
		mediaType = whatsmeow.MediaImage
	}
	resp, err := cli.Upload(ctx, data, mediaType)
	if err != nil {
		return nil, fmt.Errorf("upload: %w", err)
	}
	base := func() (url, dp *string, key, sha, encsha []byte, length *uint64) {
		return proto.String(resp.URL), proto.String(resp.DirectPath), resp.MediaKey, resp.FileSHA256, resp.FileEncSHA256, proto.Uint64(resp.FileLength)
	}

	switch kind {
	case "image":
		w, h, thumb := imageMeta(data)
		url, dp, key, sha, encsha, length := base()
		return &waE2E.Message{ImageMessage: &waE2E.ImageMessage{
			URL: url, DirectPath: dp, MediaKey: key, FileSHA256: sha, FileEncSHA256: encsha,
			FileLength: length, Mimetype: proto.String(mime), Caption: strPtr(caption),
			Width: proto.Uint32(w), Height: proto.Uint32(h), JPEGThumbnail: thumb,
		}}, nil
	case "video", "gif":
		w, h, thumb := imageMeta(data)
		url, dp, key, sha, encsha, length := base()
		return &waE2E.Message{VideoMessage: &waE2E.VideoMessage{
			URL: url, DirectPath: dp, MediaKey: key, FileSHA256: sha, FileEncSHA256: encsha,
			FileLength: length, Mimetype: proto.String(mime), Caption: strPtr(caption),
			Width: proto.Uint32(w), Height: proto.Uint32(h), JPEGThumbnail: thumb,
			Seconds: proto.Uint32(uint32(seconds)), GifPlayback: proto.Bool(kind == "gif"),
		}}, nil
	case "audio", "voice":
		url, dp, key, sha, encsha, length := base()
		return &waE2E.Message{AudioMessage: &waE2E.AudioMessage{
			URL: url, DirectPath: dp, MediaKey: key, FileSHA256: sha, FileEncSHA256: encsha,
			FileLength: length, Mimetype: proto.String(mime),
			Seconds: proto.Uint32(uint32(seconds)), PTT: proto.Bool(kind == "voice"),
		}}, nil
	case "sticker":
		w, h, _ := imageMeta(data)
		url, dp, key, sha, encsha, length := base()
		return &waE2E.Message{StickerMessage: &waE2E.StickerMessage{
			URL: url, DirectPath: dp, MediaKey: key, FileSHA256: sha, FileEncSHA256: encsha,
			FileLength: length, Mimetype: proto.String(mime),
			Width: proto.Uint32(w), Height: proto.Uint32(h),
		}}, nil
	default:
		url, dp, key, sha, encsha, length := base()
		return &waE2E.Message{DocumentMessage: &waE2E.DocumentMessage{
			URL: url, DirectPath: dp, MediaKey: key, FileSHA256: sha, FileEncSHA256: encsha,
			FileLength: length, Mimetype: proto.String(mime), Caption: strPtr(caption),
			FileName: proto.String(filename),
		}}, nil
	}
}

func strPtr(s string) *string {
	if s == "" {
		return nil
	}
	return proto.String(s)
}

func (c *Client) SendLocation(chat string, lat, lng float64, name, address string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return "", err
	}
	msg := &waE2E.Message{LocationMessage: &waE2E.LocationMessage{
		DegreesLatitude:  proto.Float64(lat),
		DegreesLongitude: proto.Float64(lng),
		Name:             strPtr(name),
		Address:          strPtr(address),
	}}
	id := cli.GenerateMessageID()
	_, err = cli.SendMessage(ctx, jid, msg, whatsmeow.SendRequestExtra{ID: types.MessageID(id)})
	return id, err
}

func (c *Client) SendPoll(chat, question string, optionsCSV string, multi bool) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return "", err
	}
	opts := []string{}
	for _, o := range strings.Split(optionsCSV, "\n") {
		if s := strings.TrimSpace(o); s != "" {
			opts = append(opts, s)
		}
	}
	if len(opts) < 2 {
		return "", errors.New("a poll needs at least two options")
	}
	msg := cli.BuildPollCreation(question, opts, func() int { if multi { return len(opts) }; return 1 }())
	id := cli.GenerateMessageID()
	_, err = cli.SendMessage(ctx, jid, msg, whatsmeow.SendRequestExtra{ID: types.MessageID(id)})
	return id, err
}

func (c *Client) SendReaction(chat, msgID, sender, emoji string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	var senderJID types.JID
	if sender != "" {
		senderJID, _ = parseJID(sender)
	}
	msg := cli.BuildReaction(jid, senderJID, types.MessageID(msgID), emoji)
	_, err = cli.SendMessage(ctx, jid, msg)
	return err
}

func (c *Client) Revoke(chat, msgID, sender string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	var senderJID types.JID
	if sender != "" {
		senderJID, _ = parseJID(sender)
	}
	msg := cli.BuildRevoke(jid, senderJID, types.MessageID(msgID))
	_, err = cli.SendMessage(ctx, jid, msg)
	return err
}

func (c *Client) Edit(chat, msgID, text string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	msg := cli.BuildEdit(jid, types.MessageID(msgID), &waE2E.Message{Conversation: proto.String(text)})
	_, err = cli.SendMessage(ctx, jid, msg)
	return err
}

// SendStatusText posts a text status update.
func (c *Client) SendStatusText(text string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	msg := &waE2E.Message{Conversation: proto.String(text)}
	id := cli.GenerateMessageID()
	_, err = cli.SendMessage(ctx, types.StatusBroadcastJID, msg, whatsmeow.SendRequestExtra{ID: types.MessageID(id)})
	return id, err
}

// SendStatusMedia posts an image or video status update.
func (c *Client) SendStatusMedia(path, kind, caption string, seconds int) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	data, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	mime := guessMime(filepath.Base(path), kind)
	msg, err := buildMediaMessage(ctx, cli, data, kind, caption, filepath.Base(path), mime, int32(seconds))
	if err != nil {
		return "", err
	}
	id := cli.GenerateMessageID()
	_, err = cli.SendMessage(ctx, types.StatusBroadcastJID, msg, whatsmeow.SendRequestExtra{ID: types.MessageID(id)})
	return id, err
}

func (c *Client) SetOnline(online bool) error {
	cli := c.cliRef()
	if cli == nil || !cli.IsConnected() {
		return errors.New("not connected")
	}
	state := types.PresenceUnavailable
	if online {
		state = types.PresenceAvailable
	}
	return cli.SendPresence(context.Background(), state)
}

func (c *Client) SubscribePresence(jid string) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	parsed, err := parseJID(jid)
	if err != nil {
		return err
	}
	if err := cli.SubscribePresence(context.Background(), parsed); err != nil {
		return err
	}
	return nil
}

func (c *Client) Typing(chat string, typing bool) error {
	cli := c.cliRef()
	if cli == nil || !cli.IsConnected() {
		return errors.New("not connected")
	}
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	state := types.ChatPresencePaused
	if typing {
		state = types.ChatPresenceComposing
	}
	return cli.SendChatPresence(context.Background(), jid, state, types.ChatPresenceMediaText)
}

// MarkRead emits read receipts for the given message IDs (JSON array of strings).
func (c *Client) MarkRead(chat, sender, idsJSON string) error {
	cli := c.cliRef()
	if cli == nil || !cli.IsConnected() {
		return errors.New("not connected")
	}
	chatJID, err := parseJID(chat)
	if err != nil {
		return err
	}
	var ids []string
	if err := jsonUnmarshal(idsJSON, &ids); err != nil {
		return err
	}
	if len(ids) == 0 {
		return nil
	}
	msgIDs := make([]types.MessageID, 0, len(ids))
	for _, id := range ids {
		msgIDs = append(msgIDs, types.MessageID(id))
	}
	var senderJID types.JID
	if sender != "" && sender != "me" {
		senderJID, _ = parseJID(sender)
	}
	return cli.MarkRead(context.Background(), msgIDs, time.Now(), chatJID, senderJID)
}

// DownloadMedia fetches an attachment using only persisted metadata, so it
// keeps working after the app restarts.
func (c *Client) DownloadMedia(directPath, mediaKeyB64, fileSHA256B64, fileEncSHA256B64, mediaTypeName, outPath string) (string, error) {
	cli := c.cliRef()
	if cli == nil {
		return "", errors.New("client not ready")
	}
	key, err1 := b64dec(mediaKeyB64)
	sha, err2 := b64dec(fileSHA256B64)
	enc, err3 := b64dec(fileEncSHA256B64)
	if err1 != nil || err2 != nil || err3 != nil {
		return "", errors.New("invalid media metadata")
	}
	if err := os.MkdirAll(filepath.Dir(outPath), 0o700); err != nil {
		return "", err
	}
	f, err := os.Create(outPath)
	if err != nil {
		return "", err
	}
	defer f.Close()
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Minute)
	defer cancel()
	err = cli.DownloadMediaWithPathToFile(ctx, directPath, enc, sha, key, mediaTypeFromName(mediaTypeName), "", true, f)
	if err != nil {
		os.Remove(outPath)
		return "", err
	}
	return outPath, nil
}

func mediaTypeFromName(name string) whatsmeow.MediaType {
	switch name {
	case "image":
		return whatsmeow.MediaImage
	case "video":
		return whatsmeow.MediaVideo
	case "audio":
		return whatsmeow.MediaAudio
	case "sticker":
		return whatsmeow.MediaImage
	default:
		return whatsmeow.MediaDocument
	}
}

// --- chat settings (mirrored to the phone through app state) ---

func (c *Client) SetChatPinned(chat string, pinned bool) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	return cli.SendAppState(context.Background(), appstate.BuildPin(jid, pinned))
}

func (c *Client) SetChatMuted(chat string, muted bool, untilMS int64) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	var end *int64
	if untilMS > 0 {
		end = &untilMS
	}
	return cli.SendAppState(context.Background(), appstate.BuildMuteAbs(jid, muted, end))
}

func (c *Client) SetChatArchived(chat string, archived bool) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	return cli.SendAppState(context.Background(), appstate.BuildArchive(jid, archived, time.Now(), nil))
}

func (c *Client) SetChatRead(chat string, read bool) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	return cli.SendAppState(context.Background(), appstate.BuildMarkChatAsRead(jid, read, time.Now(), nil))
}

func (c *Client) SetDisappearing(chat string, seconds int) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	jid, err := parseJID(chat)
	if err != nil {
		return err
	}
	return cli.SetDisappearingTimer(context.Background(), jid, time.Duration(seconds)*time.Second, time.Now())
}

// --- profile ---

func (c *Client) SetPushName(name string) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	return cli.SendAppState(context.Background(), appstate.BuildSettingPushName(name))
}

func (c *Client) SetStatusText(text string) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	return cli.SetStatusMessage(context.Background(), types.SetStatusInput{Text: &text})
}

func (c *Client) BlockUser(jidStr string, block bool) error {
	cli := c.cliRef()
	if cli == nil {
		return errors.New("not connected")
	}
	jid, err := parseJID(jidStr)
	if err != nil {
		return err
	}
	action := events.BlocklistChangeActionUnblock
	if block {
		action = events.BlocklistChangeActionBlock
	}
	_, err = cli.UpdateBlocklist(context.Background(), jid, action, "")
	return err
}
