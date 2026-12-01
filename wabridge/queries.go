package wabridge

import (
	"context"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strings"
	"time"

	"go.mau.fi/whatsmeow"
	"go.mau.fi/whatsmeow/types"
)

type Contact struct {
	JID           string `json:"jid"`
	Phone         string `json:"phone,omitempty"`
	FullName      string `json:"fullName,omitempty"`
	FirstName     string `json:"firstName,omitempty"`
	PushName      string `json:"pushName,omitempty"`
	BusinessName  string `json:"businessName,omitempty"`
	RedactedPhone string `json:"redactedPhone,omitempty"`
	Found         bool   `json:"found"`
}

type Group struct {
	JID          string        `json:"jid"`
	Name         string        `json:"name"`
	Topic        string        `json:"topic,omitempty"`
	Owner        string        `json:"owner,omitempty"`
	Created      int64         `json:"created,omitempty"`
	Locked       bool          `json:"locked"`
	Announce     bool          `json:"announce"`
	Participants []Participant `json:"participants,omitempty"`
	Count        int           `json:"count"`
}

type Participant struct {
	JID          string `json:"jid"`
	Phone        string `json:"phone,omitempty"`
	IsAdmin      bool   `json:"isAdmin"`
	IsSuperAdmin bool   `json:"isSuperAdmin"`
	DisplayName  string `json:"displayName,omitempty"`
}

// Contacts returns the locally cached address book WhatsApp syncs to linked
// devices.
func (c *Client) Contacts() (string, error) {
	cli := c.cliRef()
	if cli == nil || cli.Store == nil || cli.Store.Contacts == nil {
		return "[]", nil
	}
	all, err := cli.Store.Contacts.GetAllContacts(context.Background())
	if err != nil {
		return "", err
	}
	out := make([]Contact, 0, len(all))
	for jid, info := range all {
		if jid.Server != types.DefaultUserServer && jid.Server != types.HiddenUserServer {
			continue
		}
		out = append(out, Contact{
			JID:           jid.ToNonAD().String(),
			Phone:         jid.User,
			FullName:      info.FullName,
			FirstName:     info.FirstName,
			PushName:      info.PushName,
			BusinessName:  info.BusinessName,
			RedactedPhone: info.RedactedPhone,
			Found:         info.Found,
		})
	}
	sort.Slice(out, func(i, j int) bool {
		return displayName(out[i]) < displayName(out[j])
	})
	return marshal(out)
}

func displayName(c Contact) string {
	for _, s := range []string{c.FullName, c.FirstName, c.PushName, c.BusinessName, c.Phone} {
		if s != "" {
			return strings.ToLower(s)
		}
	}
	return c.JID
}

func (c *Client) Contact(jidStr string) (string, error) {
	cli := c.cliRef()
	if cli == nil || cli.Store == nil || cli.Store.Contacts == nil {
		return "{}", nil
	}
	jid, err := parseJID(jidStr)
	if err != nil {
		return "", err
	}
	info, err := cli.Store.Contacts.GetContact(context.Background(), jid.ToNonAD())
	if err != nil {
		return "", err
	}
	return marshal(Contact{
		JID: jid.ToNonAD().String(), Phone: jid.User, FullName: info.FullName,
		FirstName: info.FirstName, PushName: info.PushName, BusinessName: info.BusinessName,
		RedactedPhone: info.RedactedPhone, Found: info.Found,
	})
}

// CheckPhone verifies whether phone numbers (international, with +) are on
// WhatsApp. Pass a JSON array of strings.
func (c *Client) CheckPhone(phonesJSON string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	var phones []string
	if err := jsonUnmarshal(phonesJSON, &phones); err != nil {
		return "", err
	}
	res, err := cli.IsOnWhatsApp(ctx, phones)
	if err != nil {
		return "", err
	}
	type result struct {
		Query string `json:"query"`
		JID   string `json:"jid"`
		OnWA  bool   `json:"onWhatsApp"`
	}
	out := make([]result, 0, len(res))
	for _, r := range res {
		out = append(out, result{Query: r.Query, JID: r.JID.ToNonAD().String(), OnWA: r.IsIn})
	}
	return marshal(out)
}

func (c *Client) UserInfo(jidsJSON string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	var raw []string
	if err := jsonUnmarshal(jidsJSON, &raw); err != nil {
		return "", err
	}
	jids := make([]types.JID, 0, len(raw))
	for _, s := range raw {
		if j, err := parseJID(s); err == nil {
			jids = append(jids, j)
		}
	}
	if len(jids) == 0 {
		return "[]", nil
	}
	infos, err := cli.GetUserInfo(ctx, jids)
	if err != nil {
		return "", err
	}
	type result struct {
		JID       string `json:"jid"`
		About     string `json:"about,omitempty"`
		PictureID string `json:"pictureId,omitempty"`
	}
	out := make([]result, 0, len(infos))
	for jid, info := range infos {
		out = append(out, result{JID: jid.ToNonAD().String(), About: info.Status, PictureID: info.PictureID})
	}
	return marshal(out)
}

// FetchPhoto downloads a user or group avatar to outPath. Returns "" when the
// contact has no photo.
func (c *Client) FetchPhoto(jidStr, outPath string) (string, error) {
	cli := c.cliRef()
	if cli == nil || !cli.IsConnected() {
		return "", errors.New("not connected")
	}
	jid, err := parseJID(jidStr)
	if err != nil {
		return "", err
	}
	ctx, cancel := context.WithTimeout(context.Background(), 30*time.Second)
	defer cancel()
	info, err := cli.GetProfilePictureInfo(ctx, jid.ToNonAD(), nil)
	if err != nil || info == nil || info.URL == "" {
		return "", nil
	}
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, info.URL, nil)
	if err != nil {
		return "", err
	}
	resp, err := http.DefaultClient.Do(req)
	if err != nil {
		return "", err
	}
	defer resp.Body.Close()
	if resp.StatusCode != 200 {
		return "", errors.New("avatar download failed")
	}
	if err := os.MkdirAll(filepath.Dir(outPath), 0o700); err != nil {
		return "", err
	}
	f, err := os.Create(outPath)
	if err != nil {
		return "", err
	}
	defer f.Close()
	if _, err := io.Copy(f, resp.Body); err != nil {
		return "", err
	}
	return outPath, nil
}

// --- groups ---

func (c *Client) GroupList() (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	groups, err := cli.GetJoinedGroups(ctx)
	if err != nil {
		return "", err
	}
	out := make([]Group, 0, len(groups))
	for _, g := range groups {
		out = append(out, toGroup(g))
	}
	sort.Slice(out, func(i, j int) bool { return strings.ToLower(out[i].Name) < strings.ToLower(out[j].Name) })
	return marshal(out)
}

func (c *Client) GroupInfo(jidStr string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return "", err
	}
	g, err := cli.GetGroupInfo(ctx, jid)
	if err != nil {
		return "", err
	}
	return marshal(toGroup(g))
}

func toGroup(g *types.GroupInfo) Group {
	out := Group{
		JID:      g.JID.ToNonAD().String(),
		Name:     g.Name,
		Topic:    g.Topic,
		Owner:    g.OwnerJID.ToNonAD().String(),
		Created:  g.GroupCreated.UnixMilli(),
		Locked:   g.IsLocked,
		Announce: g.IsAnnounce,
		Count:    g.ParticipantCount,
	}
	for _, p := range g.Participants {
		out.Participants = append(out.Participants, Participant{
			JID:          p.JID.ToNonAD().String(),
			Phone:        p.PhoneNumber.User,
			IsAdmin:      p.IsAdmin,
			IsSuperAdmin: p.IsSuperAdmin,
			DisplayName:  p.DisplayName,
		})
	}
	return out
}

func (c *Client) groupAction(jidStr string, usersCSV string, action string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return err
	}
	jids := []types.JID{}
	for _, u := range strings.Split(usersCSV, ",") {
		u = strings.TrimSpace(u)
		if u == "" {
			continue
		}
		if j, err := parseJID(u); err == nil {
			jids = append(jids, j)
		}
	}
	if len(jids) == 0 {
		return errors.New("no participants given")
	}
	_, err = cli.UpdateGroupParticipants(ctx, jid, jids, participantChange(action))
	return err
}

func participantChange(action string) whatsmeow.ParticipantChange {
	switch action {
	case "remove":
		return whatsmeow.ParticipantChangeRemove
	case "promote":
		return whatsmeow.ParticipantChangePromote
	case "demote":
		return whatsmeow.ParticipantChangeDemote
	default:
		return whatsmeow.ParticipantChangeAdd
	}
}

func (c *Client) GroupAdd(jid, usersCSV string) error    { return c.groupAction(jid, usersCSV, "add") }
func (c *Client) GroupRemove(jid, usersCSV string) error { return c.groupAction(jid, usersCSV, "remove") }
func (c *Client) GroupPromote(jid, usersCSV string) error {
	return c.groupAction(jid, usersCSV, "promote")
}
func (c *Client) GroupDemote(jid, usersCSV string) error {
	return c.groupAction(jid, usersCSV, "demote")
}

func (c *Client) GroupSetName(jidStr, name string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return err
	}
	return cli.SetGroupName(ctx, jid, name)
}

func (c *Client) GroupSetTopic(jidStr, topic string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return err
	}
	info, err := cli.GetGroupInfo(ctx, jid)
	if err != nil {
		return err
	}
	return cli.SetGroupTopic(ctx, jid, info.TopicID, cli.GenerateMessageID(), topic)
}

func (c *Client) GroupSetPhoto(jidStr, path string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return "", err
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return "", err
	}
	return cli.SetGroupPhoto(ctx, jid, data)
}

func (c *Client) GroupAnnounce(jidStr string, announce bool) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return err
	}
	return cli.SetGroupAnnounce(ctx, jid, announce)
}

func (c *Client) GroupLeave(jidStr string) error {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return err
	}
	return cli.LeaveGroup(ctx, jid)
}

func (c *Client) GroupInviteLink(jidStr string, reset bool) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jid, err := parseJID(jidStr)
	if err != nil {
		return "", err
	}
	return cli.GetGroupInviteLink(ctx, jid, reset)
}

func (c *Client) GroupJoin(code string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	code = strings.TrimPrefix(strings.TrimSpace(code), "https://chat.whatsapp.com/")
	jid, err := cli.JoinGroupWithLink(ctx, code)
	if err != nil {
		return "", err
	}
	return jid.ToNonAD().String(), nil
}

func (c *Client) GroupCreate(name, usersCSV string) (string, error) {
	cli, ctx, cancel, err := c.ctx()
	if err != nil {
		return "", err
	}
	defer cancel()
	jids := []types.JID{}
	for _, u := range strings.Split(usersCSV, ",") {
		u = strings.TrimSpace(u)
		if u == "" {
			continue
		}
		if j, err := parseJID(u); err == nil {
			jids = append(jids, j)
		}
	}
	if len(jids) == 0 {
		return "", errors.New("a group needs at least one participant")
	}
	g, err := cli.CreateGroup(ctx, whatsmeow.ReqCreateGroup{Name: name, Participants: jids})
	if err != nil {
		return "", err
	}
	return marshal(toGroup(g))
}
