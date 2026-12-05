## POST /version
permission: NONE

Needs no authentication and no request body; the body may be omitted or `{}`. Anybody gets the `version`. A valid Session in the `Authorization` header gets `database`, `persistent` and `storageCeiling` as well; a missing or invalid token is no failure, the answer is the one for anybody.
