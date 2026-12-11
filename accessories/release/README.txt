Thanks for downloading and trying EDS, Encrypted Data Share.

== Contents ==

This folder holds the release information for EDS, which is not part of the
EDS jar itself. The OpenAPI specification of the EDS REST API, the contract
the clients are generated from, is eds-api/src/main/resources/openapi.json
(also inside the eds-api jar as openapi.json).

== Running EDS ==

EDS runs on Quarkus, either directly as a JAR, or as a container. It requires
Java 25 or later.

Without a database (EDS_DB_URL), EDS refuses to start. For tests and demos,
set EDS_TEST_STONE=true: that test stone uses an in-memory H2 database, and all
data is lost when it stops. It says so in its log and in its health check.

  EDS_TEST_STONE=true java -jar eds-rune.jar

For production, EDS uses an existing PostgreSQL database. The database, user
and password must be prepared by a database administrator, for example:

  CREATE ROLE eds_user WITH LOGIN PASSWORD 'secret';
  CREATE DATABASE eds WITH OWNER = eds_user;

EDS is then started with the connection details, and creates the tables
itself at startup:

  EDS_DB_URL=jdbc:postgresql://dbserver:5432/eds \
  EDS_DB_USERNAME=eds_user \
  EDS_DB_PASSWORD=secret \
  EDS_MASTERKEY_URL=file:///etc/eds/masterkey \
  java -jar eds-rune.jar

If the database cannot be reached at startup, EDS stays not ready and retries
until it is reachable. EDS 2.0 requires a fresh database, as earlier versions
cannot be upgraded in place.

The MasterKey protects all that is stored and is never stored itself: a file
of random bytes from a CSPRNG: 16 bytes is the least EDS accepts, 32 or more
are recommended (e.g. head -c 48 /dev/urandom | base64 -w0), readable only
by the user who runs EDS, or an https source. Without a source EDS starts
locked, until the Stone Administrator sends the MasterKey request.
Keep a copy of it apart from the backups of the database.

A new EDS has no accounts. Whoever first logs in with its one-time claim code
becomes its Stone Administrator: EDS prints the code in its log at each start
while it has no accounts (or takes EDS_CLAIM_CODE, at least 16 characters).
Claim it at once, before it can be reached from outside, and keep the log to
yourself until then. The answer of the claim holds the account recovery code
of the Stone Administrator, shown once: write it down.

See RUNNING.md in the EDS sources for all options, including the container
setup and the health checks.
