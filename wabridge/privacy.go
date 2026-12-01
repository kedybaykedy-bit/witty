package wabridge

import (
	"context"
	"errors"
	"strings"
	"time"

	"go.mau.fi/whatsmeow/appstate"
	"go.mau.fi/whatsmeow/types"
)

// StatusPrivacy reports who the user's status updates go to. The exception list
// (blacklist/whitelist) is currently read-only: WhatsApp only lets the primary
// phone edit it, but the mode itself can be changed here.
func (c *Client) StatusPrivacy() (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	privs, err := cli.GetStatusPrivacy(ctx)
	if err != nil {
		return "", err
	}
	type entry struct {
		Type    string   `json:"type"`
		List    []string `json:"list"`
		Default bool     `json:"default"`
	}
	out := make([]entry, 0, len(privs))
	for _, p := range privs {
		e := entry{Type: string(p.Type), Default: p.IsDefault}
		for _, j := range p.List {
			e.List = append(e.List, j.ToNonAD().String())
		}
		out = append(out, e)
	}
	return marshal(out)
}

// SetStatusPrivacy accepts all | contacts | blacklist | none.
func (c *Client) SetStatusPrivacy(mode string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	m := map[string]types.PrivacySetting{
		"all":       types.PrivacySettingAll,
		"contacts":  types.PrivacySettingContacts,
		"blacklist": types.PrivacySettingContactBlacklist,
		"none":      types.PrivacySettingNone,
	}[strings.ToLower(strings.TrimSpace(mode))]
	if m == "" {
		return errors.New("bilinmeyen durum gizliliği modu")
	}
	_, err = cli.SetPrivacySetting(ctx, types.PrivacySettingTypeStatus, m)
	return err
}

// BlockedList returns the server-side block list as a JSON array of JIDs.
func (c *Client) BlockedList() (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	list, err := cli.GetBlocklist(ctx, "")
	if err != nil {
		return "", err
	}
	type item struct {
		JID string `json:"jid"`
	}
	out := make([]item, 0, len(list.Items))
	for _, b := range list.Items {
		if !b.Active {
			continue
		}
		jid := b.PN
		if jid.IsEmpty() {
			jid = b.LID
		}
		out = append(out, item{JID: jid.ToNonAD().String()})
	}
	return marshal(out)
}

// BlockState exposes the generic privacy settings the settings screen shows.
func (c *Client) PrivacySettings() (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	s, err := cli.TryFetchPrivacySettings(ctx, false)
	if err != nil {
		return "", err
	}
	return marshal(map[string]string{
		"groupAdd": string(s.GroupAdd),
		"lastSeen": string(s.LastSeen),
		"status":   string(s.Status),
		"profile":  string(s.Profile),
		"readReceipts": string(s.ReadReceipts),
	})
}

// SyncAppState pulls the chat-level app-state patches (read markers, mute, pin,
// archive) so changes made on the phone are reflected here. whatsmeow emits the
// matching events while applying the patches.
func (c *Client) SyncAppState() error {
	cli := c.cliRef()
	if cli == nil || !cli.IsConnected() {
		return errors.New("not connected")
	}
	ctx, cancel := context.WithTimeout(context.Background(), 120*time.Second)
	defer cancel()
	// FetchAppState takes *patch collection* names (regular_low, regular_high,
	// critical_block), not index names like markChatAsRead.
	//   regular_low  -> markChatAsRead, pin_v1, archive
	//   regular_high -> mute, starred messages
	collections := []appstate.WAPatchName{
		appstate.WAPatchRegularLow,
		appstate.WAPatchRegularHigh,
	}
	for _, name := range collections {
		if err := cli.FetchAppState(ctx, name, true, false); err != nil {
			c.pushLog("W", "appstate", string(name)+": "+err.Error())
		}
	}
	return nil
}
