## POST /version
permission: NONE

Needs no authentication and no request body; the body may be omitted or `{}`. Anybody gets the `version` and `persistent` (whether the data survives a restart; absent until the database has been reached). A valid Session in the `Authorization` header gets `database` and `storageCeiling` as well; a missing or invalid token is no failure, the answer is the one for anybody.
