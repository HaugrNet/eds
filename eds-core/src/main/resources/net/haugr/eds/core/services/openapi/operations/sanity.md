## POST /sanitized
permission: SANITY
- IDENTIFICATION_WARNING: The Member isn't a Trustee of the Circle `circleId`.

**Fields:**

| Field | Required | Notes |
|---|---|---|
| `circleId` | no | Only failures in this Circle; the Member must be its administrator, or have the role `ADMIN`. A Member who isn't a Trustee of the Circle is answered `IDENTIFICATION_WARNING` (404), a Trustee with a lower trust level `AUTHORIZATION_WARNING` (403). |
| `since` | no | Only failures after this time (UTC). |

Without `circleId`, an administrator gets the failures in all Circles, and
a Circle administrator gets those in the Circles they administer.
