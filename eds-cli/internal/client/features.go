package client

import (
	"context"
	"net/url"
	"strconv"
)

// The operations for one room, the features a stone offers (FEATURES.md) and
// the status of a stone (STATUS.md).
var (
	OpCircle = Operation{"GET", "/circles/{circleId}", "", "FetchCircleResponse"}

	OpFeatures        = Operation{"GET", "/features", "", "FeatureResponse"}
	OpOfferFeature    = Operation{"PUT", "/features/{feature}", "FeatureRequest", "FeatureResponse"}
	OpWithdrawFeature = Operation{"DELETE", "/features/{feature}", "", "FeatureResponse"}

	OpStatus            = Operation{"GET", "/status", "", "StatusResponse"}
	OpStatusKeys        = Operation{"GET", "/status/keys", "", "StatusKeyResponse"}
	OpCreateStatusKey   = Operation{"POST", "/status/keys", "StatusKeyRequest", "StatusKeyResponse"}
	OpWithdrawStatusKey = Operation{"DELETE", "/status/keys/{label}", "", "StatusKeyResponse"}
)

// Feature is a feature which the stone offers.
type Feature struct {
	Name        string `json:"name"`
	Version     int    `json:"version"`
	Declaration string `json:"declaration,omitempty"`
}

// FeatureRequest offers a feature, by its declaration.
type FeatureRequest struct {
	Declaration string `json:"declaration"`
}

// FeatureResponse lists the features of the stone.
type FeatureResponse struct {
	Envelope
	Features []Feature `json:"features"`
}

// StatusSample is one sample of a series of the status.
type StatusSample struct {
	Sequence int64              `json:"sequence"`
	Time     string             `json:"time"`
	Values   map[string]float64 `json:"values"`
}

// StatusSeries is a series of samples, the oldest first.
type StatusSeries struct {
	Interval int            `json:"interval"`
	Samples  []StatusSample `json:"samples"`
}

// StatusResponse is what a stone tells about itself.
type StatusResponse struct {
	Envelope
	Name         string        `json:"name"`
	Version      string        `json:"version"`
	Awake        bool          `json:"awake"`
	Time         string        `json:"time"`
	Started      string        `json:"started"`
	Database     string        `json:"database"`
	Persistent   *bool         `json:"persistent"`
	DatabaseMark string        `json:"databaseMark"`
	Load         *StatusSeries `json:"load"`
	Day          *StatusSeries `json:"day"`
	Inventory    *StatusSeries `json:"inventory"`
}

// StatusKeyRequest names a new status key.
type StatusKeyRequest struct {
	Label string `json:"label"`
}

// StatusKeyResponse lists the labels of the status keys, or carries a new
// key.
type StatusKeyResponse struct {
	Envelope
	Keys []string `json:"keys"`
	Key  string   `json:"key"`
}

func init() {
	for name, value := range map[string]any{
		"Feature": Feature{}, "FeatureRequest": FeatureRequest{}, "FeatureResponse": FeatureResponse{},
		"StatusSample": StatusSample{}, "StatusSeries": StatusSeries{}, "StatusResponse": StatusResponse{},
		"StatusKeyRequest": StatusKeyRequest{}, "StatusKeyResponse": StatusKeyResponse{},
	} {
		Types[name] = value
	}
}

// --- Rooms ------------------------------------------------------------------

// Circle returns one room, with its shared value.
func (c *Client) Circle(ctx context.Context, token, circleID string) (*Circle, error) {
	out := &FetchCircleResponse{}
	if err := c.callAt(ctx, OpCircle, "/circles/"+id(circleID), token, nil, out, &out.Envelope); err != nil {
		return nil, err
	}
	if len(out.Circles) == 0 {
		return &Circle{CircleID: circleID}, nil
	}
	return &out.Circles[0], nil
}

// --- Features ----------------------------------------------------------------------

// Features lists the features the stone offers.
func (c *Client) Features(ctx context.Context, token string) ([]Feature, error) {
	out := &FeatureResponse{}
	err := c.call(ctx, OpFeatures, token, nil, out, &out.Envelope)
	return out.Features, err
}

// OfferFeature lets the stone offer a feature, by its declaration; Stone
// Administrator only.
func (c *Client) OfferFeature(ctx context.Context, token, name, declaration string) error {
	out := &FeatureResponse{}
	return c.callAt(ctx, OpOfferFeature, "/features/"+id(name), token, FeatureRequest{Declaration: declaration}, out, &out.Envelope)
}

// WithdrawFeature stops the stone offering a feature; no room may have it.
func (c *Client) WithdrawFeature(ctx context.Context, token, name string) error {
	out := &FeatureResponse{}
	return c.callAt(ctx, OpWithdrawFeature, "/features/"+id(name), token, nil, out, &out.Envelope)
}

// --- Status ---------------------------------------------------------------------

// Status asks a stone for its status. The bearer is a status key, or the
// session of the Stone Administrator. since is the last sample of the load
// which the caller has (0 for all); history asks for the day and all kept
// inventories.
func (c *Client) Status(ctx context.Context, bearer string, since int64, history bool) (*StatusResponse, error) {
	values := url.Values{}
	if since > 0 {
		values.Set("since", strconv.FormatInt(since, 10))
	}
	if history {
		values.Set("history", "true")
	}
	path := "/status"
	if len(values) > 0 {
		path += "?" + values.Encode()
	}
	out := &StatusResponse{}
	err := c.callAt(ctx, OpStatus, path, bearer, nil, out, &out.Envelope)
	return out, err
}

// StatusKeys lists the labels of the status keys of the stone.
func (c *Client) StatusKeys(ctx context.Context, token string) ([]string, error) {
	out := &StatusKeyResponse{}
	err := c.call(ctx, OpStatusKeys, token, nil, out, &out.Envelope)
	return out.Keys, err
}

// CreateStatusKey makes a status key with a label; the key is returned
// once.
func (c *Client) CreateStatusKey(ctx context.Context, token, label string) (string, error) {
	out := &StatusKeyResponse{}
	err := c.call(ctx, OpCreateStatusKey, token, StatusKeyRequest{Label: label}, out, &out.Envelope)
	return out.Key, err
}

// WithdrawStatusKey withdraws the status key with the label.
func (c *Client) WithdrawStatusKey(ctx context.Context, token, label string) error {
	out := &StatusKeyResponse{}
	return c.callAt(ctx, OpWithdrawStatusKey, "/status/keys/"+id(label), token, nil, out, &out.Envelope)
}
