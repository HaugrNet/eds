package client

import (
	"context"
	"encoding/base64"
	"net/url"
	"strconv"

	"github.com/HaugrNet/eds/eds-cli/internal/exit"
)

// Operation is one operation of the API that the client uses. Request and
// Response name the contract's schemas ("" for none).
type Operation struct {
	Method   string
	Path     string
	Request  string
	Response string
}

// The operations this client uses; the contract test checks them all. The one act which lasts is the change of a setting (Settings
// with changes): a JSON operation which carries the account and its passphrase (a Proof), and has no resource form.
var (
	OpVersion = Operation{"POST", "/version", "", "VersionResponse"}
	OpLogin   = Operation{"POST", "/members/login", "ProcessMemberRequest", "ProcessMemberResponse"}
	OpLogout  = Operation{"POST", "/members/logout", "ProcessMemberRequest", "ProcessMemberResponse"}

	OpMyTrustees = Operation{"POST", "/trustees/fetchTrustees", "FetchTrusteeRequest", "FetchTrusteeResponse"}
	OpCircles    = Operation{"GET", "/circles", "", "FetchCircleResponse"}

	OpMember       = Operation{"GET", "/members/{memberId}", "", "FetchMemberResponse"}
	OpUpdateMember = Operation{"POST", "/members/updateMember", "ProcessMemberRequest", "ProcessMemberResponse"}

	OpListRoot   = Operation{"GET", "/data", "", "FetchDataResponse"}
	OpListFolder = Operation{"GET", "/data/{dataId}", "", "FetchDataResponse"}
	OpAddData    = Operation{"POST", "/data", "ProcessDataRequest", "ProcessDataResponse"}
	OpUpdateData = Operation{"PUT", "/data/{dataId}", "ProcessDataRequest", "ProcessDataResponse"}
	OpDeleteData = Operation{"DELETE", "/data/{dataId}", "", "ProcessDataResponse"}
	OpMoveData   = Operation{"POST", "/data/{dataId}/move", "ProcessDataRequest", "ProcessDataResponse"}
	OpUpload     = Operation{"PUT", "/data/{dataId}/content", "", "ProcessDataResponse"}
	OpDownload   = Operation{"GET", "/data/{dataId}/content", "", ""}
	OpHead       = Operation{"HEAD", "/data/{dataId}/content", "", ""}

	OpSettings = Operation{"POST", "/settings", "SettingRequest", "SettingResponse"}
)

// Operations lists them for the contract test.
var Operations = []Operation{
	OpVersion, OpLogin, OpLogout,
	OpMyTrustees, OpCircles,
	OpMember, OpUpdateMember,
	OpListRoot, OpListFolder, OpAddData, OpUpdateData, OpDeleteData, OpMoveData, OpUpload, OpDownload, OpHead,
	OpSettings,
	OpCircle,
	OpFeatures, OpOfferFeature, OpWithdrawFeature,
	OpStatus, OpStatusKeys, OpCreateStatusKey, OpWithdrawStatusKey,
}

// The credential types, trust levels and roles of the contract.
const (
	CredentialPassphrase = "PASSPHRASE"
	CredentialSession    = "SESSION"

	TrustRead  = "READ"
	TrustWrite = "WRITE"
	TrustAdmin = "ADMIN"
	TrustSysop = "SYSOP"

	TypeFolder = "folder"
)

// Proof is the account and its passphrase: what the acts which last carry in place of a session (the stone refuses a session for
// them, so that a token which leaves without the passphrase cannot give anyone lasting access). It is Tolk's own account on the
// stone, with the passphrase the container keeps for it.
type Proof struct {
	Account    string
	Passphrase string
}

// ProcessMemberRequest carries credentials and changes of an account.
type ProcessMemberRequest struct {
	AccountName    string `json:"accountName,omitempty"`
	Credential     string `json:"credential,omitempty"`
	CredentialType string `json:"credentialType,omitempty"`
	NewCredential  string `json:"newCredential,omitempty"`
	ClaimCode      string `json:"claimCode,omitempty"`
}

// ProcessMemberResponse is the answer to it.
type ProcessMemberResponse struct {
	Envelope
	MemberID string `json:"memberId"`
	Session  string `json:"session"`
	// RecoveryKey is the account recovery code (Base64 of its 32 bytes),
	// which the stone gives once: when the Member has chosen the passphrase
	// (a claim, the first own passphrase). Empty in every other answer.
	RecoveryKey string `json:"recoveryKey"`
}

// Trustee is a membership: a user in a room, with an access level.
type Trustee struct {
	MemberID     string `json:"memberId"`
	AccountName  string `json:"accountName"`
	Avatar       string `json:"avatar"`
	CircleID     string `json:"circleId"`
	CircleName   string `json:"circleName"`
	CircleAvatar string `json:"circleAvatar"`
	TrustLevel   string `json:"trustLevel"`
	PublicKey    string `json:"publicKey"`
	Added        string `json:"added"`
	Changed      string `json:"changed"`
}

// FetchTrusteeRequest asks for memberships with the session in the body.
type FetchTrusteeRequest struct {
	Credential     string `json:"credential"`
	CredentialType string `json:"credentialType"`
	CircleID       string `json:"circleId,omitempty"`
	MemberID       string `json:"memberId,omitempty"`
}

// FetchTrusteeResponse lists memberships.
type FetchTrusteeResponse struct {
	Envelope
	Trustees []Trustee `json:"trustees"`
}

// Circle is a room.
type Circle struct {
	CircleID   string `json:"circleId"`
	CircleName string `json:"circleName"`
	Avatar     string `json:"avatar"`
	CircleKey  string `json:"circleKey"`
	Chamber    bool   `json:"chamber"`
	Added      string `json:"added"`
}

// FetchCircleResponse lists rooms.
type FetchCircleResponse struct {
	Envelope
	Circles []Circle `json:"circles"`
}

// Member is a user's account.
type Member struct {
	MemberID    string `json:"memberId"`
	AccountName string `json:"accountName"`
	MemberRole  string `json:"memberRole"`
	// The first Stone Administrator: it claimed the stone, and alone makes,
	// unmakes or deletes administrators.
	FirstAdministrator bool `json:"firstAdministrator"`
	// An administrator made the account and knows its passphrase: the stone
	// allows nothing but the change of the passphrase, the own account and
	// the logout until the Member has chosen their own.
	MustChangePassphrase bool   `json:"mustChangePassphrase"`
	Avatar               string `json:"avatar"`
	Settings             string `json:"settings"`
	PublicKey            string `json:"publicKey"`
	Vault                string `json:"vault"`
	Added                string `json:"added"`
}

// FetchMemberResponse lists users, and for one user their rooms.
type FetchMemberResponse struct {
	Envelope
	Members []Member `json:"members"`
	Circles []Circle `json:"circles"`
}

// Metadata describes a file or folder.
type Metadata struct {
	DataID    string `json:"dataId"`
	CircleID  string `json:"circleId"`
	FolderID  string `json:"folderId"`
	DataName  string `json:"dataName"`
	TypeName  string `json:"typeName"`
	MediaType string `json:"mediaType"`
	Size      int64  `json:"size"`
	Added     string `json:"added"`
}

// IsFolder reports whether the entry is a folder.
func (m Metadata) IsFolder() bool { return m.TypeName == TypeFolder }

// FetchDataResponse is a page of a folder's entries.
type FetchDataResponse struct {
	Envelope
	Metadata []Metadata `json:"metadata"`
	Records  int64      `json:"records"`
}

// ProcessDataRequest registers, renames, moves or copies a file or folder.
type ProcessDataRequest struct {
	CircleID       string `json:"circleId,omitempty"`
	TargetCircleID string `json:"targetCircleId,omitempty"`
	FolderID       string `json:"folderId,omitempty"`
	TargetFolderID string `json:"targetFolderId,omitempty"`
	DataName       string `json:"dataName,omitempty"`
	TypeName       string `json:"typeName,omitempty"`
	MediaType      string `json:"mediaType,omitempty"`
}

// ProcessDataResponse is the answer to it, and to an upload.
type ProcessDataResponse struct {
	Envelope
	DataID string `json:"dataId"`
	Etag   string `json:"etag"`
}

// SettingRequest reads the stone's settings, after storing the changes.
type SettingRequest struct {
	AccountName    string            `json:"accountName,omitempty"`
	Credential     string            `json:"credential"`
	CredentialType string            `json:"credentialType"`
	Settings       map[string]string `json:"settings,omitempty"`
}

// SettingResponse has all settings, and the choices of those with a fixed
// set of values.
type SettingResponse struct {
	Envelope
	Settings      map[string]string   `json:"settings"`
	AllowedValues map[string][]string `json:"allowedValues"`
}

// Types maps the contract's schema names to the Go types, for the contract
// test.
var Types = map[string]any{
	"VersionResponse":       VersionResponse{},
	"ProcessMemberRequest":  ProcessMemberRequest{},
	"ProcessMemberResponse": ProcessMemberResponse{},
	"FetchTrusteeRequest":   FetchTrusteeRequest{},
	"FetchTrusteeResponse":  FetchTrusteeResponse{},
	"Trustee":               Trustee{},
	"FetchCircleResponse":   FetchCircleResponse{},
	"Circle":                Circle{},
	"FetchMemberResponse":   FetchMemberResponse{},
	"Member":                Member{},
	"FetchDataResponse":     FetchDataResponse{},
	"Metadata":              Metadata{},
	"ProcessDataRequest":    ProcessDataRequest{},
	"ProcessDataResponse":   ProcessDataResponse{},
	"SettingRequest":        SettingRequest{},
	"SettingResponse":       SettingResponse{},
}

func b64(text string) string { return base64.StdEncoding.EncodeToString([]byte(text)) }

func id(value string) string { return url.PathEscape(value) }

// Version asks the stone for its version and kind of system; needs no login.
func (c *Client) Version(ctx context.Context) (*VersionResponse, error) {
	out := &VersionResponse{}
	return out, c.call(ctx, OpVersion, "", struct{}{}, out, &out.Envelope)
}

// Login starts a session with the account's passphrase and returns its token.
func (c *Client) Login(ctx context.Context, account, passphrase string) (string, error) {
	token, _, err := c.LoginAs(ctx, account, passphrase)
	return token, err
}

// LoginAs is Login, and also returns the ID of the account.
func (c *Client) LoginAs(ctx context.Context, account, passphrase string) (token, memberID string, err error) {
	out, err := c.LoginAnswer(ctx, account, passphrase)
	if err != nil {
		return "", "", err
	}
	return out.Session, out.MemberID, nil
}

// LoginAnswer is Login with the whole answer: the login which claims a
// fresh stone also holds the account recovery code of its first account.
func (c *Client) LoginAnswer(ctx context.Context, account, passphrase string) (*ProcessMemberResponse, error) {
	in := ProcessMemberRequest{AccountName: account, Credential: b64(passphrase), CredentialType: CredentialPassphrase, ClaimCode: c.ClaimCode}
	out := &ProcessMemberResponse{}
	if err := c.call(ctx, OpLogin, "", in, out, &out.Envelope); err != nil {
		return nil, err
	}
	if out.Session == "" {
		return nil, exit.New(exit.Other, "the stone returned no session token")
	}
	return out, nil
}

// Logout ends the session with the given token.
func (c *Client) Logout(ctx context.Context, token string) error {
	in := ProcessMemberRequest{Credential: token, CredentialType: CredentialSession}
	out := &ProcessMemberResponse{}
	return c.call(ctx, OpLogout, "", in, out, &out.Envelope)
}

// MyTrustees lists the rooms the account is in, with its access to each. An
// account in no room gets an empty list. The stone answers this list without
// the secrets of the memberships (null, also where there is one), and Tolk
// needs none: it does not read chambers.
func (c *Client) MyTrustees(ctx context.Context, token string) ([]Trustee, error) {
	out := &FetchTrusteeResponse{}
	err := c.call(ctx, OpMyTrustees, "", FetchTrusteeRequest{Credential: token, CredentialType: CredentialSession}, out, &out.Envelope)
	if out.ReturnCode == 404 || out.ReturnCode == 403 {
		return nil, nil
	}
	return out.Trustees, err
}

// Circles lists the rooms the account may see; the Stone Administrator
// sees all. The rows carry the flag `chamber`, not the shared value.
func (c *Client) Circles(ctx context.Context, token string) ([]Circle, error) {
	out := &FetchCircleResponse{}
	err := c.call(ctx, OpCircles, token, nil, out, &out.Envelope)
	return out.Circles, err
}

// Member returns one user and the rooms they are in.
func (c *Client) Member(ctx context.Context, token, memberID string) (*FetchMemberResponse, error) {
	out := &FetchMemberResponse{}
	return out, c.callAt(ctx, OpMember, "/members/"+id(memberID), token, nil, out, &out.Envelope)
}

// ChangePassphrase replaces the passphrase of an account. It returns the
// account recovery code the stone made (Base64): the first passphrase a
// Member chooses for an account an administrator made gets one; empty if none.
func (c *Client) ChangePassphrase(ctx context.Context, account, current, next string) (string, error) {
	out := &ProcessMemberResponse{}
	in := ProcessMemberRequest{AccountName: account, Credential: b64(current), CredentialType: CredentialPassphrase, NewCredential: b64(next)}
	err := c.call(ctx, OpUpdateMember, "", in, out, &out.Envelope)
	return out.RecoveryKey, err
}

// List returns all entries of a folder, or of a room's top level when
// folderID is empty, page by page. Hidden entries (the chat) are left out.
func (c *Client) List(ctx context.Context, token, circleID, folderID string) ([]Metadata, error) {
	var all []Metadata
	for page := 1; ; page++ {
		out := &FetchDataResponse{}
		query := "?pageSize=100&pageNumber=" + strconv.Itoa(page)
		var err error
		if folderID == "" {
			err = c.callAt(ctx, OpListRoot, "/data?circleId="+url.QueryEscape(circleID)+"&"+query[1:], token, nil, out, &out.Envelope)
		} else {
			err = c.callAt(ctx, OpListFolder, "/data/"+id(folderID)+query, token, nil, out, &out.Envelope)
		}
		if err != nil {
			return nil, err
		}
		all = append(all, out.Metadata...)
		if len(out.Metadata) == 0 || int64(len(all)) >= out.Records {
			return all, nil
		}
	}
}

// AddData registers a file (without content yet) or, with TypeFolder, makes
// a folder. An empty FolderID means the room's top level.
func (c *Client) AddData(ctx context.Context, token string, in ProcessDataRequest) (string, error) {
	out := &ProcessDataResponse{}
	err := c.call(ctx, OpAddData, token, in, out, &out.Envelope)
	return out.DataID, err
}

// UpdateData renames an entry (DataName) or moves it to a folder of its
// room (FolderID).
func (c *Client) UpdateData(ctx context.Context, token, dataID string, change ProcessDataRequest) error {
	out := &ProcessDataResponse{}
	return c.callAt(ctx, OpUpdateData, "/data/"+id(dataID), token, change, out, &out.Envelope)
}

// DeleteData deletes a file, or an empty folder.
func (c *Client) DeleteData(ctx context.Context, token, dataID string) error {
	out := &ProcessDataResponse{}
	return c.callAt(ctx, OpDeleteData, "/data/"+id(dataID), token, nil, out, &out.Envelope)
}

// MoveData moves a file to another room of the same stone.
func (c *Client) MoveData(ctx context.Context, token, dataID string, target ProcessDataRequest) (string, error) {
	out := &ProcessDataResponse{}
	err := c.callAt(ctx, OpMoveData, "/data/"+id(dataID)+"/move", token, target, out, &out.Envelope)
	return out.DataID, err
}

// Settings reads the stone's settings; every administrator may.
func (c *Client) Settings(ctx context.Context, token string) (*SettingResponse, error) {
	out := &SettingResponse{}
	in := SettingRequest{Credential: token, CredentialType: CredentialSession}
	return out, c.call(ctx, OpSettings, "", in, out, &out.Envelope)
}

// ChangeSettings stores the changes (all or none) and reads the settings;
// only the Stone Administrator may, with their passphrase: a change lasts.
func (c *Client) ChangeSettings(ctx context.Context, proof Proof, changes map[string]string) (*SettingResponse, error) {
	out := &SettingResponse{}
	in := SettingRequest{AccountName: proof.Account, Credential: b64(proof.Passphrase), CredentialType: CredentialPassphrase, Settings: changes}
	return out, c.call(ctx, OpSettings, "", in, out, &out.Envelope)
}
