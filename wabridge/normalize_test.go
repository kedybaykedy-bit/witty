package wabridge

import (
	"encoding/json"
	"testing"
	"time"

	"go.mau.fi/whatsmeow/proto/waCommon"
	"go.mau.fi/whatsmeow/proto/waE2E"
	"go.mau.fi/whatsmeow/types"
	"go.mau.fi/whatsmeow/types/events"
	"google.golang.org/protobuf/proto"
)

func textEvent(text string) *events.Message {
	return &events.Message{
		Info: types.MessageInfo{
			MessageSource: types.MessageSource{
				Chat:     types.NewJID("905551112233", types.DefaultUserServer),
				Sender:   types.NewJID("905551112233", types.DefaultUserServer),
				IsFromMe: false,
			},
			ID:        "MSG1",
			Timestamp: time.Unix(1700000000, 0),
			PushName:  "Ayşe",
		},
		Message: &waE2E.Message{Conversation: proto.String(text)},
	}
}

func TestTextMessageNormalisation(t *testing.T) {
	m := buildMsg(textEvent("merhaba"), "")
	if m.Kind != "text" {
		t.Fatalf("kind = %q, want text", m.Kind)
	}
	if m.Text != "merhaba" {
		t.Fatalf("text = %q", m.Text)
	}
	if m.Chat != "905551112233@s.whatsapp.net" {
		t.Fatalf("chat = %q", m.Chat)
	}
	if m.ChatKind != "dm" {
		t.Fatalf("chatKind = %q", m.ChatKind)
	}
	if m.TS != 1700000000000 {
		t.Fatalf("ts = %d", m.TS)
	}
}

func TestGroupMessageKeepsSender(t *testing.T) {
	evt := textEvent("selam grup")
	evt.Info.Chat = types.NewJID("120363000000000001", types.GroupServer)
	evt.Info.IsGroup = true
	m := buildMsg(evt, "")
	if m.ChatKind != "group" {
		t.Fatalf("chatKind = %q", m.ChatKind)
	}
	if m.Sender != "905551112233@s.whatsapp.net" {
		t.Fatalf("sender = %q", m.Sender)
	}
}

func TestLIDChatFallsBackToPhoneNumber(t *testing.T) {
	evt := textEvent("lid mesajı")
	evt.Info.Chat = types.NewJID("999999999999999", types.HiddenUserServer)
	evt.Info.Sender = types.NewJID("999999999999999", types.HiddenUserServer)
	evt.Info.SenderAlt = types.NewJID("905551112233", types.DefaultUserServer)
	m := buildMsg(evt, "")
	if m.Chat != "905551112233@s.whatsapp.net" {
		t.Fatalf("chat = %q, want phone-number JID", m.Chat)
	}
}

func TestImageMessageCarriesDownloadMetadata(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{ImageMessage: &waE2E.ImageMessage{
		URL:           proto.String("https://mmg.whatsapp.net/x"),
		DirectPath:    proto.String("/v/t62/x"),
		MediaKey:      []byte{1, 2, 3},
		FileSHA256:    []byte{4, 5, 6},
		FileEncSHA256: []byte{7, 8, 9},
		FileLength:    proto.Uint64(12345),
		Mimetype:      proto.String("image/jpeg"),
		Caption:       proto.String("bak"),
		Width:         proto.Uint32(800),
		Height:        proto.Uint32(600),
	}}
	m := buildMsg(evt, "")
	if m.Kind != "image" {
		t.Fatalf("kind = %q", m.Kind)
	}
	if m.Media == nil {
		t.Fatal("media is nil")
	}
	if m.Media.DirectPath != "/v/t62/x" || m.Media.Length != 12345 {
		t.Fatalf("media = %+v", m.Media)
	}
	if m.Media.MediaKey == "" || m.Media.FileSHA256 == "" {
		t.Fatal("media keys were not base64 encoded")
	}
	if m.Media.Width != 800 || m.Media.Height != 600 {
		t.Fatalf("dimensions = %dx%d", m.Media.Width, m.Media.Height)
	}
	if m.Caption != "bak" {
		t.Fatalf("caption = %q", m.Caption)
	}
}

func TestVoiceNoteIsPTT(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{AudioMessage: &waE2E.AudioMessage{
		Mimetype: proto.String("audio/ogg; codecs=opus"),
		Seconds:  proto.Uint32(12),
		PTT:      proto.Bool(true),
	}}
	m := buildMsg(evt, "")
	if m.Kind != "voice" {
		t.Fatalf("kind = %q, want voice", m.Kind)
	}
	if m.Media.Seconds != 12 || !m.Media.PTT {
		t.Fatalf("media = %+v", m.Media)
	}
}

func TestReactionMessage(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{ReactionMessage: &waE2E.ReactionMessage{
		Key:  &waCommon.MessageKey{ID: proto.String("TARGET1")},
		Text: proto.String("👍"),
	}}
	m := buildMsg(evt, "")
	if m.Kind != "reaction" || m.Reaction == nil {
		t.Fatalf("kind = %q", m.Kind)
	}
	if m.Reaction.Target != "TARGET1" || m.Reaction.Emoji != "👍" {
		t.Fatalf("reaction = %+v", m.Reaction)
	}
}

func TestRevokeMessage(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{ProtocolMessage: &waE2E.ProtocolMessage{
		Type: waE2E.ProtocolMessage_REVOKE.Enum(),
		Key:  &waCommon.MessageKey{ID: proto.String("TARGET2")},
	}}
	m := buildMsg(evt, "")
	if m.Kind != "revoke" || m.Revoke == nil || m.Revoke.Target != "TARGET2" {
		t.Fatalf("revoke = %+v (kind %q)", m.Revoke, m.Kind)
	}
}

func TestEditMessage(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{ProtocolMessage: &waE2E.ProtocolMessage{
		Type: waE2E.ProtocolMessage_MESSAGE_EDIT.Enum(),
		Key:  &waCommon.MessageKey{ID: proto.String("TARGET3")},
		EditedMessage: &waE2E.Message{
			Conversation: proto.String("düzeltilmiş"),
		},
	}}
	m := buildMsg(evt, "")
	if m.Kind != "edit" || m.Edit == nil || m.Edit.Text != "düzeltilmiş" {
		t.Fatalf("edit = %+v", m.Edit)
	}
}

func TestQuoteAndForwardedFlags(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{ExtendedTextMessage: &waE2E.ExtendedTextMessage{
		Text: proto.String("yanıt"),
		ContextInfo: &waE2E.ContextInfo{
			StanzaID:   proto.String("ORIG"),
			IsForwarded: proto.Bool(true),
			QuotedMessage: &waE2E.Message{
				Conversation: proto.String("orijinal"),
			},
		},
	}}
	m := buildMsg(evt, "")
	if m.Kind != "text" || m.Text != "yanıt" {
		t.Fatalf("m = %+v", m)
	}
	if m.Quote == nil || m.Quote.ID != "ORIG" || m.Quote.Text != "orijinal" {
		t.Fatalf("quote = %+v", m.Quote)
	}
	if !m.Forwarded {
		t.Fatal("forwarded flag lost")
	}
}

func TestPollMessage(t *testing.T) {
	evt := textEvent("")
	evt.Message = &waE2E.Message{PollCreationMessage: &waE2E.PollCreationMessage{
		Name: proto.String("Cumartesi?"),
		Options: []*waE2E.PollCreationMessage_Option{
			{OptionName: proto.String("Sinema")},
			{OptionName: proto.String("Piknik")},
		},
		SelectableOptionsCount: proto.Uint32(1),
	}}
	m := buildMsg(evt, "")
	if m.Kind != "poll" || m.Poll == nil || len(m.Poll.Options) != 2 {
		t.Fatalf("poll = %+v", m.Poll)
	}
	if m.Poll.Name != "Cumartesi?" {
		t.Fatalf("name = %q", m.Poll.Name)
	}
}

func TestJSONRoundTrip(t *testing.T) {
	m := buildMsg(textEvent("json"), "")
	b, err := json.Marshal(m)
	if err != nil {
		t.Fatal(err)
	}
	var back Msg
	if err := json.Unmarshal(b, &back); err != nil {
		t.Fatal(err)
	}
	if back.Text != "json" || back.Kind != "text" {
		t.Fatalf("round trip lost data: %+v", back)
	}
}
