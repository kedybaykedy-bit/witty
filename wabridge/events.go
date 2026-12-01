package wabridge

import (
	"context"
	"encoding/base64"
	"encoding/json"
	"strings"
	"time"

	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/proto/waHistorySync"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
)

func marshal(v any) (string, error) {
	b, err := json.Marshal(v)
	if err != nil {
		return "", err
	}
	return string(b), nil
}

func b64(b []byte) string {
	if len(b) == 0 {
		return ""
	}
	return base64.StdEncoding.EncodeToString(b)
}

// MediaInfo is everything needed to download an attachment later, even after
// an app restart (the proto message itself is not kept in memory).
type MediaInfo struct {
	MediaType     string `json:"mediaType"`
	DirectPath    string `json:"directPath"`
	MediaKey      string `json:"mediaKey"`
	FileSHA256    string `json:"fileSha256"`
	FileEncSHA256 string `json:"fileEncSha256"`
	Length        uint64 `json:"length"`
	Mimetype      string `json:"mimetype,omitempty"`
	Filename      string `json:"filename,omitempty"`
	Seconds       uint32 `json:"seconds,omitempty"`
	Width         uint32 `json:"width,omitempty"`
	Height        uint32 `json:"height,omitempty"`
	PTT           bool   `json:"ptt,omitempty"`
	GIF           bool   `json:"gif,omitempty"`
	Animated      bool   `json:"animated,omitempty"`
	PageCount     uint32 `json:"pageCount,omitempty"`
	Thumb         string `json:"thumb,omitempty"`
}

type Quote struct {
	ID      string `json:"id"`
	Sender  string `json:"sender,omitempty"`
	Text    string `json:"text,omitempty"`
	Kind    string `json:"kind,omitempty"`
	FromMe  bool   `json:"fromMe,omitempty"`
	Media   string `json:"media,omitempty"`
	Caption string `json:"caption,omitempty"`
}

type Reaction struct {
	Target string `json:"target"`
	Sender string `json:"sender,omitempty"`
	Emoji  string `json:"emoji"`
}

type Revoke struct {
	Target string `json:"target"`
	Sender string `json:"sender,omitempty"`
}

type Edit struct {
	Target string `json:"target"`
	Text   string `json:"text"`
}

type Location struct {
	Lat      float64 `json:"lat"`
	Lng      float64 `json:"lng"`
	Name     string  `json:"name,omitempty"`
	Address  string  `json:"address,omitempty"`
	Live     bool    `json:"live,omitempty"`
	Accuracy uint32  `json:"accuracy,omitempty"`
}

type VCard struct {
	DisplayName string `json:"displayName"`
	Vcard       string `json:"vcard"`
}

type Poll struct {
	Name    string   `json:"name"`
	Options []string `json:"options"`
	Multi   bool     `json:"multi,omitempty"`
}

type LinkPreview struct {
	URL   string `json:"url"`
	Title string `json:"title,omitempty"`
	Desc  string `json:"desc,omitempty"`
	Thumb string `json:"thumb,omitempty"`
}

// Msg is the normalized message shape consumed by the Android layer.
type Msg struct {
	Evt        string     `json:"evt"`
	ID         string     `json:"id"`
	Chat       string     `json:"chat"`
	ChatKind   string     `json:"chatKind"`
	Sender     string     `json:"sender"`
	SenderAlt  string     `json:"senderAlt,omitempty"`
	SenderName string     `json:"senderName,omitempty"`
	FromMe     bool       `json:"fromMe"`
	TS         int64      `json:"ts"`
	Kind       string     `json:"kind"`
	Text       string     `json:"text,omitempty"`
	Caption    string     `json:"caption,omitempty"`
	Media      *MediaInfo `json:"media,omitempty"`
	Quote      *Quote     `json:"quote,omitempty"`
	Reaction   *Reaction  `json:"reaction,omitempty"`
	Revoke     *Revoke    `json:"revoke,omitempty"`
	Edit       *Edit      `json:"edit,omitempty"`
	Location   *Location  `json:"location,omitempty"`
	VCards     []VCard    `json:"vcards,omitempty"`
	Poll       *Poll      `json:"poll,omitempty"`
	Link       *LinkPreview `json:"link,omitempty"`
	ViewOnce   bool       `json:"viewOnce,omitempty"`
	Ephemeral  bool       `json:"ephemeral,omitempty"`
	Forwarded  bool       `json:"forwarded,omitempty"`
	ExpiresIn  uint32     `json:"expiresIn,omitempty"`
	History    bool       `json:"history,omitempty"`
	Status     string     `json:"status,omitempty"`
}

func (c *Client) onEvent(raw any) {
	switch evt := raw.(type) {
	case *events.Connected:
		c.push(map[string]any{"evt": "connected"})
	case *events.Disconnected:
		c.push(map[string]any{"evt": "disconnected"})
	case *events.LoggedOut:
		c.push(map[string]any{"evt": "logged_out", "reason": evt.Reason.String()})
	case *events.ConnectFailure:
		c.push(map[string]any{"evt": "connect_failure", "reason": evt.Reason.String(), "msg": evt.Message})
	case *events.StreamError:
		c.push(map[string]any{"evt": "stream_error", "code": evt.Code})
	case *events.TemporaryBan:
		c.push(map[string]any{"evt": "banned", "code": evt.Code.String(), "expire": evt.Expire.Milliseconds()})
	case *events.PairSuccess:
		c.push(map[string]any{"evt": "pair_success", "jid": evt.ID.String(), "business": evt.BusinessName, "platform": evt.Platform})
	case *events.PairError:
		c.push(map[string]any{"evt": "pair_error", "err": errorString(evt.Error)})
	case *events.Message:
		if shouldSkipMessage(evt) {
			return
		}
		c.pushRaw(c.messageJSON(evt, false))
	case *events.HistorySync:
		c.emitHistory(evt)
	case *events.Receipt:
		c.emitReceipt(evt)
	case *events.ChatPresence:
		c.push(map[string]any{
			"evt":    "typing",
			"chat":   evt.Chat.ToNonAD().String(),
			"sender": evt.Sender.ToNonAD().String(),
			"state":  string(evt.State),
			"media":  string(evt.Media),
		})
	case *events.Presence:
		state := "available"
		if evt.Unavailable {
			state = "unavailable"
		}
		c.push(map[string]any{
			"evt":      "presence",
			"jid":      evt.From.ToNonAD().String(),
			"state":    state,
			"lastSeen": evt.LastSeen.UnixMilli(),
		})
	case *events.Contact:
		c.push(map[string]any{
			"evt":       "contact",
			"jid":       evt.JID.ToNonAD().String(),
			"fullName":  evt.Action.GetFullName(),
			"firstName": evt.Action.GetFirstName(),
			"removed":   evt.Action == nil,
		})
	case *events.PushName:
		c.push(map[string]any{
			"evt":      "push_name",
			"jid":      evt.JID.ToNonAD().String(),
			"pushName": evt.NewPushName,
		})
	case *events.Picture:
		c.push(map[string]any{
			"evt":     "picture",
			"jid":     evt.JID.ToNonAD().String(),
			"id":      evt.PictureID,
			"removed": evt.Remove,
		})
	case *events.UserAbout:
		c.push(map[string]any{"evt": "about", "jid": evt.JID.ToNonAD().String(), "text": evt.Status})
	case *events.Pin:
		c.push(map[string]any{"evt": "chat_pin", "chat": evt.JID.ToNonAD().String(), "pinned": evt.Action.GetPinned()})
	case *events.Mute:
		c.push(map[string]any{"evt": "chat_mute", "chat": evt.JID.ToNonAD().String(), "muted": evt.Action.GetMuted(), "until": evt.Action.GetMuteEndTimestamp()})
	case *events.Archive:
		c.push(map[string]any{"evt": "chat_archive", "chat": evt.JID.ToNonAD().String(), "archived": evt.Action.GetArchived()})
	case *events.MarkChatAsRead:
		c.push(map[string]any{"evt": "chat_read", "chat": evt.JID.ToNonAD().String()})
	case *events.ClearChat:
		c.push(map[string]any{"evt": "chat_clear", "chat": evt.JID.ToNonAD().String(), "until": evt.Timestamp.UnixMilli()})
	case *events.DeleteChat:
		c.push(map[string]any{"evt": "chat_delete", "chat": evt.JID.ToNonAD().String()})
	case *events.GroupInfo:
		c.push(map[string]any{"evt": "group_info", "chat": evt.JID.ToNonAD().String(), "joinReason": evt.JoinReason})
	case *events.JoinedGroup:
		c.push(map[string]any{"evt": "group_joined", "chat": evt.GroupInfo.JID.ToNonAD().String(), "reason": evt.Reason})
	case *events.CallOffer:
		c.push(map[string]any{"evt": "call_offer", "from": evt.CallCreator.ToNonAD().String(), "video": false, "callID": evt.CallID})
	case *events.CallTerminate:
		c.push(map[string]any{"evt": "call_terminate", "reason": evt.Reason, "callID": evt.CallID})
	case *events.UndecryptableMessage:
		c.push(map[string]any{
			"evt":    "undecryptable",
			"chat":   evt.Info.Chat.ToNonAD().String(),
			"sender": evt.Info.Sender.ToNonAD().String(),
			"id":     evt.Info.ID,
			"ts":     evt.Info.Timestamp.UnixMilli(),
		})
	case *events.AppStateSyncComplete:
		c.push(map[string]any{"evt": "appstate_sync", "name": string(evt.Name)})
	case *events.OfflineSyncPreview:
		c.push(map[string]any{"evt": "offline_preview", "messages": evt.Messages, "receipts": evt.Receipts})
	case *events.OfflineSyncCompleted:
		c.push(map[string]any{"evt": "offline_done", "count": evt.Count})
	}
}

// shouldSkipMessage drops protocol traffic that is not user content: history
// sync requests/responses, app state key shares and other peer data operations.
// They are addressed to our own account and used to surface as "system message"
// bubbles in a conversation with ourselves.
func shouldSkipMessage(evt *events.Message) bool {
	if evt.Info.Category == "peer" {
		return true
	}
	if pm := evt.Message.GetProtocolMessage(); pm != nil {
		switch pm.GetType() {
		case waE2E.ProtocolMessage_REVOKE,
			waE2E.ProtocolMessage_MESSAGE_EDIT,
			waE2E.ProtocolMessage_EPHEMERAL_SETTING:
			return false
		}
		return true
	}
	return false
}

// canonicalise rewrites LID addresses to phone-number JIDs so one person never
// ends up as two separate conversations.
func (c *Client) canonicalise(m *Msg) {
	client := c.cliRef()
	if client == nil || client.Store == nil || client.Store.LIDs == nil {
		return
	}
	ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
	defer cancel()
	fix := func(raw string) string {
		if !strings.HasSuffix(raw, "@lid") {
			return raw
		}
		jid, err := types.ParseJID(raw)
		if err != nil {
			return raw
		}
		pn, err := client.Store.LIDs.GetPNForLID(ctx, jid)
		if err != nil || pn.IsEmpty() {
			return raw
		}
		return pn.ToNonAD().String()
	}
	if m.ChatKind == "dm" {
		m.Chat = fix(m.Chat)
	}
	if m.Sender != "" {
		m.Sender = fix(m.Sender)
	}
}

func (c *Client) emitReceipt(evt *events.Receipt) {
	ids := make([]string, 0, len(evt.MessageIDs))
	for _, id := range evt.MessageIDs {
		ids = append(ids, string(id))
	}
	c.push(map[string]any{
		"evt":    "receipt",
		"chat":   evt.Chat.ToNonAD().String(),
		"sender": evt.Sender.ToNonAD().String(),
		"ids":    ids,
		"type":   string(evt.Type),
		"ts":     evt.Timestamp.UnixMilli(),
	})
}

func (c *Client) messageJSON(evt *events.Message, history bool) string {
	m := buildMsg(evt, c.mediaDir)
	c.canonicalise(m)
	m.History = history
	out, err := marshal(m)
	if err != nil {
		return `{"evt":"error","msg":"marshal failed"}`
	}
	return out
}

func buildMsg(evt *events.Message, _ string) *Msg {
	info := evt.Info
	chat := info.Chat.ToNonAD()
	if chat.Server == types.HiddenUserServer {
		// LID-addressed direct chats are normalised to the phone-number JID so
		// history, receipts and replies all land in one conversation.
		var alt types.JID
		if info.IsFromMe {
			alt = info.RecipientAlt.ToNonAD()
		} else {
			alt = info.SenderAlt.ToNonAD()
		}
		if !alt.IsEmpty() && alt.Server == types.DefaultUserServer {
			chat = alt
		}
	}
	msg := &Msg{
		Evt:        "msg",
		ID:         info.ID,
		Chat:       chat.String(),
		ChatKind:   jidKind(chat),
		Sender:     info.Sender.ToNonAD().String(),
		SenderName: info.PushName,
		FromMe:     info.IsFromMe,
		TS:         info.Timestamp.UnixMilli(),
		ViewOnce:   evt.IsViewOnce || evt.IsViewOnceV2,
		Ephemeral:  evt.IsEphemeral,
		Status:     "sent",
	}
	if !info.SenderAlt.IsEmpty() {
		msg.SenderAlt = info.SenderAlt.ToNonAD().String()
	}
	if msg.FromMe {
		msg.Sender = ""
	}
	classifyMessage(evt, msg)
	return msg
}

func classifyMessage(evt *events.Message, out *Msg) {
	msg := evt.Message
	if msg == nil {
		out.Kind = "unsupported"
		return
	}

	// Edits and revokes arrive as protocol messages.
	if pm := msg.GetProtocolMessage(); pm != nil {
		switch pm.GetType() {
		case waE2E.ProtocolMessage_REVOKE:
			out.Kind = "revoke"
			out.Revoke = &Revoke{Target: pm.GetKey().GetID(), Sender: pm.GetKey().GetParticipant()}
			return
		case waE2E.ProtocolMessage_MESSAGE_EDIT:
			out.Kind = "edit"
			edited := pm.GetEditedMessage()
			out.Edit = &Edit{Target: pm.GetKey().GetID(), Text: edited.GetConversation()}
			if edited.GetExtendedTextMessage() != nil {
				out.Edit.Text = edited.GetExtendedTextMessage().GetText()
			}
			out.Text = out.Edit.Text
			return
		case waE2E.ProtocolMessage_EPHEMERAL_SETTING:
			out.Kind = "system"
			out.ExpiresIn = pm.GetEphemeralExpiration()
			out.Text = "disappearing"
			return
		default:
			// HISTORY_SYNC_NOTIFICATION, APP_STATE_SYNC_KEY_SHARE, etc.
			out.Kind = "system"
			out.Text = "protocol"
			return
		}
	}

	if r := msg.GetReactionMessage(); r != nil {
		out.Kind = "reaction"
		out.Reaction = &Reaction{Target: r.GetKey().GetID(), Sender: r.GetKey().GetParticipant(), Emoji: r.GetText()}
		return
	}

	if media, kind := mediaFromMessage(msg); media != nil {
		out.Kind = kind
		out.Media = media
		switch kind {
		case "image":
			out.Caption = msg.GetImageMessage().GetCaption()
		case "video", "gif":
			out.Caption = msg.GetVideoMessage().GetCaption()
		case "document":
			out.Caption = msg.GetDocumentMessage().GetCaption()
		}
		out.Quote = quoteFrom(ctxOf(msg), evt.Info.Sender.ToNonAD().String())
		out.Forwarded = ctxOf(msg) != nil && ctxOf(msg).GetIsForwarded()
		return
	}

	if v := msg.GetConversation(); v != "" {
		out.Kind = "text"
		out.Text = v
	}
	if et := msg.GetExtendedTextMessage(); et != nil {
		out.Kind = "text"
		out.Text = et.GetText()
		out.Quote = quoteFrom(et.GetContextInfo(), evt.Info.Sender.ToNonAD().String())
		out.Forwarded = et.GetContextInfo().GetIsForwarded()
		if et.GetMatchedText() != "" {
			out.Link = &LinkPreview{
				URL:   et.GetMatchedText(),
				Title: et.GetTitle(),
				Desc:  et.GetDescription(),
				Thumb: b64(et.GetJPEGThumbnail()),
			}
		}
	}

	if loc := msg.GetLocationMessage(); loc != nil {
		out.Kind = "location"
		out.Location = &Location{
			Lat:      loc.GetDegreesLatitude(),
			Lng:      loc.GetDegreesLongitude(),
			Name:     loc.GetName(),
			Address:  loc.GetAddress(),
			Accuracy: loc.GetAccuracyInMeters(),
		}
	}
	if live := msg.GetLiveLocationMessage(); live != nil {
		out.Kind = "location"
		out.Location = &Location{
			Lat:  live.GetDegreesLatitude(),
			Lng:  live.GetDegreesLongitude(),
			Live: true,
		}
	}

	if ct := msg.GetContactMessage(); ct != nil {
		out.Kind = "contact"
		out.VCards = []VCard{{DisplayName: ct.GetDisplayName(), Vcard: ct.GetVcard()}}
	}
	if ca := msg.GetContactsArrayMessage(); ca != nil {
		out.Kind = "contact"
		for _, ct := range ca.GetContacts() {
			out.VCards = append(out.VCards, VCard{DisplayName: ct.GetDisplayName(), Vcard: ct.GetVcard()})
		}
	}

	if poll := msg.GetPollCreationMessage(); poll != nil {
		out.Kind = "poll"
		out.Poll = pollFrom(poll.GetName(), poll.GetOptions(), poll.GetSelectableOptionsCount() > 1)
	}
	if poll := msg.GetPollCreationMessageV2(); poll != nil {
		out.Kind = "poll"
		out.Poll = pollFrom(poll.GetName(), poll.GetOptions(), poll.GetSelectableOptionsCount() > 1)
	}
	if poll := msg.GetPollCreationMessageV3(); poll != nil {
		out.Kind = "poll"
		out.Poll = pollFrom(poll.GetName(), poll.GetOptions(), poll.GetSelectableOptionsCount() > 1)
	}

	if out.Kind == "" {
		out.Kind = "unsupported"
	}
}

func pollFrom(name string, opts []*waE2E.PollCreationMessage_Option, multi bool) *Poll {
	p := &Poll{Name: name, Multi: multi}
	for _, o := range opts {
		p.Options = append(p.Options, o.GetOptionName())
	}
	return p
}

func ctxOf(msg *waE2E.Message) *waE2E.ContextInfo {
	switch {
	case msg.GetExtendedTextMessage() != nil:
		return msg.GetExtendedTextMessage().GetContextInfo()
	case msg.GetImageMessage() != nil:
		return msg.GetImageMessage().GetContextInfo()
	case msg.GetVideoMessage() != nil:
		return msg.GetVideoMessage().GetContextInfo()
	case msg.GetAudioMessage() != nil:
		return msg.GetAudioMessage().GetContextInfo()
	case msg.GetDocumentMessage() != nil:
		return msg.GetDocumentMessage().GetContextInfo()
	case msg.GetStickerMessage() != nil:
		return msg.GetStickerMessage().GetContextInfo()
	}
	return nil
}

func quoteFrom(ci *waE2E.ContextInfo, _ string) *Quote {
	if ci == nil || ci.GetStanzaID() == "" {
		return nil
	}
	q := &Quote{ID: ci.GetStanzaID(), Sender: ci.GetParticipant()}
	if quoted := ci.GetQuotedMessage(); quoted != nil {
		if t := quoted.GetConversation(); t != "" {
			q.Text, q.Kind = t, "text"
		}
		if et := quoted.GetExtendedTextMessage(); et != nil {
			q.Text, q.Kind = et.GetText(), "text"
		}
		if im := quoted.GetImageMessage(); im != nil {
			q.Kind, q.Caption, q.Media = "image", im.GetCaption(), "image"
		}
		if vm := quoted.GetVideoMessage(); vm != nil {
			q.Kind, q.Caption, q.Media = "video", vm.GetCaption(), "video"
		}
		if am := quoted.GetAudioMessage(); am != nil {
			q.Kind, q.Media = "audio", "audio"
		}
		if dm := quoted.GetDocumentMessage(); dm != nil {
			q.Kind, q.Caption, q.Media = "document", dm.GetFileName(), "document"
		}
		if sm := quoted.GetStickerMessage(); sm != nil {
			q.Kind, q.Media = "sticker", "sticker"
		}
	}
	return q
}

func mediaFromMessage(msg *waE2E.Message) (*MediaInfo, string) {
	if im := msg.GetImageMessage(); im != nil {
		return &MediaInfo{
			MediaType: "image", DirectPath: im.GetDirectPath(), MediaKey: b64(im.GetMediaKey()),
			FileSHA256: b64(im.GetFileSHA256()), FileEncSHA256: b64(im.GetFileEncSHA256()),
			Length: im.GetFileLength(), Mimetype: im.GetMimetype(),
			Width: im.GetWidth(), Height: im.GetHeight(), Thumb: b64(im.GetJPEGThumbnail()),
		}, "image"
	}
	if vm := msg.GetVideoMessage(); vm != nil {
		kind := "video"
		if vm.GetGifPlayback() {
			kind = "gif"
		}
		return &MediaInfo{
			MediaType: "video", DirectPath: vm.GetDirectPath(), MediaKey: b64(vm.GetMediaKey()),
			FileSHA256: b64(vm.GetFileSHA256()), FileEncSHA256: b64(vm.GetFileEncSHA256()),
			Length: vm.GetFileLength(), Mimetype: vm.GetMimetype(), Seconds: vm.GetSeconds(),
			Width: vm.GetWidth(), Height: vm.GetHeight(), Thumb: b64(vm.GetJPEGThumbnail()), GIF: vm.GetGifPlayback(),
		}, kind
	}
	if am := msg.GetAudioMessage(); am != nil {
		kind := "audio"
		if am.GetPTT() {
			kind = "voice"
		}
		return &MediaInfo{
			MediaType: "audio", DirectPath: am.GetDirectPath(), MediaKey: b64(am.GetMediaKey()),
			FileSHA256: b64(am.GetFileSHA256()), FileEncSHA256: b64(am.GetFileEncSHA256()),
			Length: am.GetFileLength(), Mimetype: am.GetMimetype(), Seconds: am.GetSeconds(), PTT: am.GetPTT(),
		}, kind
	}
	if dm := msg.GetDocumentMessage(); dm != nil {
		return &MediaInfo{
			MediaType: "document", DirectPath: dm.GetDirectPath(), MediaKey: b64(dm.GetMediaKey()),
			FileSHA256: b64(dm.GetFileSHA256()), FileEncSHA256: b64(dm.GetFileEncSHA256()),
			Length: dm.GetFileLength(), Mimetype: dm.GetMimetype(), Filename: dm.GetFileName(),
			PageCount: dm.GetPageCount(), Thumb: b64(dm.GetJPEGThumbnail()),
		}, "document"
	}
	if sm := msg.GetStickerMessage(); sm != nil {
		return &MediaInfo{
			MediaType: "sticker", DirectPath: sm.GetDirectPath(), MediaKey: b64(sm.GetMediaKey()),
			FileSHA256: b64(sm.GetFileSHA256()), FileEncSHA256: b64(sm.GetFileEncSHA256()),
			Length: sm.GetFileLength(), Mimetype: sm.GetMimetype(), Animated: sm.GetIsAnimated(),
			Width: sm.GetWidth(), Height: sm.GetHeight(),
		}, "sticker"
	}
	return nil, ""
}

// emitHistory turns a history sync blob into chat metadata plus message batches
// so the UI can bulk-insert instead of handling thousands of single events.
func (c *Client) emitHistory(evt *events.HistorySync) {
	if evt.Data == nil {
		return
	}
	cli := c.cliRef()
	for _, m := range evt.Data.GetPhoneNumberToLidMappings() {
		pn, lid := m.GetPnJID(), m.GetLidJID()
		if pn == "" || lid == "" {
			continue
		}
		c.push(map[string]any{"evt": "lid_map", "lid": lid, "pn": pn})
	}
	for _, conv := range evt.Data.GetConversations() {
		chatJID, err := types.ParseJID(conv.GetID())
		if err != nil {
			continue
		}
		canonical := chatJID.ToNonAD()
		if canonical.Server == types.HiddenUserServer && conv.GetPnJID() != "" {
			if pn, err := types.ParseJID(conv.GetPnJID()); err == nil && !pn.IsEmpty() {
				canonical = pn.ToNonAD()
			}
		}
		c.push(map[string]any{
			"evt":        "chat_meta",
			"chat":       canonical.String(),
			"raw":        chatJID.ToNonAD().String(),
			"pn":         canonical.String(),
			"chatKind":   jidKind(chatJID),
			"name":       displayNameOf(conv),
			"unread":     conv.GetUnreadCount(),
			// unreadSet distinguishes a real 0 from a missing field: the proto
			// field is optional, and history chunks that only carry messages
			// leave it unset.
			"unreadSet":  conv.UnreadCount != nil,
			"syncType":   evt.Data.GetSyncType().String(),
			"pinned":     conv.GetPinned(),
			"archived":   conv.GetArchived(),
			"mutedUntil": conv.GetMuteEndTime(),
			"lastTS":     conv.GetLastMsgTimestamp(),
			"ephemeral":  conv.GetEphemeralExpiration(),
		})

		batch := make([]*Msg, 0, 40)
		flush := func() {
			if len(batch) == 0 {
				return
			}
			c.push(map[string]any{"evt": "history_batch", "messages": batch})
			batch = make([]*Msg, 0, 40)
		}
		for _, hm := range conv.GetMessages() {
			webMsg := hm.GetMessage()
			if webMsg == nil {
				continue
			}
			parsed, err := cli.ParseWebMessage(canonical, webMsg)
			if err != nil || parsed == nil {
				continue
			}
			batch = append(batch, buildMsg(parsed, c.mediaDir))
			if len(batch) >= 40 {
				flush()
			}
		}
		flush()
	}
	c.push(map[string]any{"evt": "history_sync_done", "progress": evt.Data.GetProgress(), "syncType": evt.Data.GetSyncType().String()})
}

func displayNameOf(conv *waHistorySync.Conversation) string {
	if conv.GetDisplayName() != "" {
		return conv.GetDisplayName()
	}
	return conv.GetName()
}

var _ = time.Now
