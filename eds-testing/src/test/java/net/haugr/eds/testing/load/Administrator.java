/*
 * EDS, Encrypted Data Share - open source Cryptographic Sharing system.
 * Copyright (c) 2016-2026, haugr.net
 * mailto: eds AT haugr DOT net
 *
 * EDS is free software; you can redistribute it and/or modify it under the
 * terms of the Apache License, as published by the Apache Software Foundation.
 *
 * EDS is distributed in the hope that it will be useful, but WITHOUT ANY
 * WARRANTY; without even the implied warranty of MERCHANTABILITY or FITNESS
 * FOR A PARTICULAR PURPOSE. See the Apache License for more details.
 *
 * You should have received a copy of the Apache License, version 2, along with
 * this program; If not, you can download a copy of the License
 * here: https://www.apache.org/licenses/
 */
package net.haugr.eds.testing.load;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicLong;

/**
 * <p>The Stone Administrator of the test: it claims the stone (or logs in
 * to it), offers the features, and during the load keeps changing who is on
 * the stone, which is the part the users can't do: accounts and rooms come
 * and go, access is given, lowered and taken, invitations are accepted.</p>
 *
 * <p>Each such cycle also checks the rules under load: a reader may not
 * write, a removed trustee may not read, a deleted account may not log
 * in.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
final class Administrator implements Runnable {

    /** A request to rotate a Circle Secret does nothing until it is older than 10 minutes: the first one waits a minute longer. */
    private static final Duration ROOM_AGE = Duration.ofMinutes(11);

    /** The refusals of a request the rules forbid. */
    private static final Set<Integer> REFUSED = Set.of(401, 403, 404);

    private final World world;
    private final Http http;
    private final SplittableRandom random;
    private final List<JsonNode> status = new ArrayList<>();
    private long lastSequence = 0;
    /**
     * Numbers the names of what the cycles make. Only the thread of {@link #run()}
     * uses it; an AtomicLong all the same, so no write of it can be torn.
     */
    private final AtomicLong counter = new AtomicLong();
    private final long started = System.nanoTime();
    private long lastSanity = started;
    /** When the last rotation was asked for (System.nanoTime), or null before the first. */
    private Long lastRotation = null;

    Administrator(final World world) {
        this.world = world;
        this.http = new Http(world.url, world.metrics);
        this.random = new SplittableRandom(world.settings.seed() * 17);
    }

    Http http() {
        return http;
    }

    /** The body of an act which needs the passphrase of the Stone Administrator, not its Session. */
    private ObjectNode asAdmin() {
        return Http.passphraseBody(world.settings.admin(), world.settings.passphrase());
    }

    /** Deletes an account, with the passphrase. */
    void deleteAccount(final String operation, final String memberId) {
        http.postPatiently(operation, "/members/deleteMember", asAdmin().put("memberId", memberId));
    }

    /** Deletes a room, with the passphrase. */
    private void deleteRoom(final String operation, final String circleId) {
        http.postPatiently(operation, "/circles/deleteCircle", asAdmin().put("circleId", circleId));
    }

    /** Logs in; on an empty stone this claims it. */
    void login() {
        final ObjectNode body = Http.object()
                .put("accountName", world.settings.admin()).put("credential", World.base64(world.settings.passphrase()));
        if (world.settings.claimCode() != null) {
            body.put("claimCode", world.settings.claimCode());
        }
        final Http.Reply reply = http.postPatiently("admin.login", "/members/login", body);
        if (!reply.ok()) {
            throw new IllegalStateException("The Stone Administrator '" + world.settings.admin() + "' can't log in: " + reply.describe());
        }
        http.session(reply.text("session"));
    }

    /** Offers Rune's features, so rooms can have them. */
    void offerFeatures() {
        for (final Map.Entry<String, String> declaration : world.declarations.entrySet()) {
            final Http.Reply reply = http.put("admin.feature.offer", "/features/" + declaration.getKey(), Http.object().put("declaration", declaration.getValue()));
            if (!reply.ok()) {
                throw new IllegalStateException("The stone refused the feature " + declaration.getKey() + ": " + reply.describe());
            }
        }
    }

    /**
     * Makes an account, as an administrator does: with a passphrase the
     * administrator knows, and the Member then chooses their own, which the
     * stone requires before it allows anything else.
     *
     * @param operation The name of the request in the metrics
     * @param name      The account's name
     * @param passphrase The passphrase the Member chooses
     * @return The reply of the creation, or of the choosing if that failed
     */
    private Http.Reply makeAccount(final String operation, final String name, final String passphrase) {
        final String made = World.passphrase();
        final Http.Reply created = http.postPatiently(operation, "/members/createMember", asAdmin()
                .put("newAccountName", name).put("newCredential", World.base64(made)).put("memberRole", "STANDARD"));
        if (!created.ok()) {
            return created;
        }
        try (Http user = new Http(world.url, world.metrics)) {
            final Http.Reply chosen = user.postPatiently(operation + ".choose", "/members/updateMember", Http.object().put("accountName", name)
                    .put("credential", World.base64(made)).put("credentialType", "PASSPHRASE").put("newCredential", World.base64(passphrase)));
            return chosen.ok() ? created : chosen;
        }
    }

    /** Makes an account; its member ID. */
    String createUser(final String name, final String passphrase) {
        final Http.Reply reply = makeAccount("admin.user.create", name, passphrase);
        if (!reply.ok()) {
            throw new IllegalStateException("The stone refused the user " + name + ": " + reply.describe());
        }
        return reply.text("memberId");
    }

    // =========================================================================
    // During the load
    // =========================================================================

    @Override
    public void run() {
        while (!world.stopping) {
            final int choice = random.nextInt(20);
            try {
                if (choice < 6) {
                    accountCycle();
                } else if (choice < 8) {
                    invitationCycle();
                } else if (choice < 10) {
                    roomCycle(random.nextBoolean());
                } else if (choice < 12) {
                    dataTypeCycle();
                } else if (choice < 13) {
                    featureCycle();
                } else if (choice < 15) {
                    statusKeyCycle();
                } else if (choice < 16) {
                    http.post("admin.settings", "/settings", http.sessionBody());
                } else if (choice < 18) {
                    http.get("admin.members", "/members");
                    http.get("admin.circles", "/circles");
                } else if (choice < 19) {
                    rotateRoom();
                } else {
                    sanity();
                }
            } catch (RuntimeException e) {
                world.metrics.tally("admin", Metrics.Outcome.FAILED, 0, 0, 0, "the test failed: " + e);
            }
            pause(random.nextInt(50, 300));
        }
    }

    /**
     * The Circle Secret of a shared room is rotated (RUNTIME.md, "Rotating a
     * Circle Secret"): the Stone Administrator sets it due, and the next
     * request of a user in the room starts it, so its content is re-encrypted
     * under the load. What the users keep is compared byte for byte at the end,
     * as always. The first when the rooms are older than 10 minutes (a request
     * does nothing for a younger Circle Secret), then one each
     * {@code eds.load.rotate.every}: a stone rotates each Circle once a year
     * by default, so a rotation all the time would load it with
     * re-encryption no stone in use has. A run shorter than that has the
     * rotations of the churn only.
     */
    private void rotateRoom() {
        final long now = System.nanoTime();
        if ((now - started >= ROOM_AGE.toNanos()) && rotationDue(lastRotation, now, world.settings.rotateEvery()) && !world.rooms.isEmpty()) {
            lastRotation = now;
            final World.Room room = world.rooms.get(random.nextInt(world.rooms.size()));
            http.put("admin.room.rotate", "/circles/" + room.circleId() + "/rotation", null);
        }
    }

    /**
     * Whether the next rotation is due: the first when there is none yet, then one a period.
     *
     * @param last  When the last was asked for (System.nanoTime), or null
     * @param now   Now (System.nanoTime)
     * @param every The period
     * @return Whether one is due
     */
    static boolean rotationDue(final Long last, final long now, final Duration every) {
        return (last == null) || ((now - last) >= every.toNanos());
    }

    /**
     * An account comes and goes: made, given a room, writes and reads,
     * becomes a reader, loses the room, is deleted, and can't log in any
     * more.
     */
    private void accountCycle() {
        final long number = counter.incrementAndGet();
        final String name = world.run + "-churn" + number;
        final String passphrase = World.passphrase();
        final Http.Reply created = makeAccount("churn.user.create", name, passphrase);
        if (!created.ok()) {
            return;
        }
        final String memberId = created.text("memberId");
        final String circleId = createRoom(world.run + "-churn-room" + number, true);
        try (Http user = new Http(world.url, world.metrics)) {
            if (circleId != null) {
                http.postPatiently("churn.trustee.add", "/trustees/addTrustee", asAdmin().put("circleId", circleId).put("memberId", memberId).put("trustLevel", "WRITE"));
            }
            final Http.Reply login = user.postPatiently("churn.login", "/members/login", Http.object().put("accountName", name).put("credential", World.base64(passphrase)));
            if (login.ok() && (circleId != null)) {
                user.session(login.text("session"));
                churnWork(user, circleId);

                http.postPatiently("churn.trustee.alter", "/trustees/alterTrustee", asAdmin().put("circleId", circleId).put("memberId", memberId).put("trustLevel", "READ"));
                user.get("churn.read.as.reader", "/data?circleId=" + circleId + "&pageSize=10&pageNumber=1");
                final Http.Reply refused = user.json("churn.write.as.reader", "POST", "/circles/" + circleId + "/features/chat/entries",
                        Http.object().put("kind", "message").put("content", World.base64("{\"v\":1,\"text\":\"must be refused\"}")), REFUSED);
                user.verdict("check.reader.cannot.write", !refused.ok(), "a reader wrote a message in " + circleId);

                http.delete("churn.trustee.remove", "/circles/" + circleId + "/trustees/" + memberId);
                final Http.Reply gone = user.json("churn.read.after.removal", "GET", "/data?circleId=" + circleId + "&pageSize=10&pageNumber=1", null, REFUSED);
                user.verdict("check.removed.cannot.read", !gone.ok(), "a removed trustee read the room " + circleId);
            }
            deleteAccount("churn.user.delete", memberId);
            final Http.Reply after = user.jsonPatiently("churn.login.after.delete", "POST", "/members/login",
                    Http.object().put("accountName", name).put("credential", World.base64(passphrase)), REFUSED);
            user.verdict("check.deleted.cannot.login", !after.ok(), "the deleted account " + name + " logged in");
        }
        if (circleId != null) {
            deleteRoom("churn.room.delete", circleId);
        }
    }

    /** What a short-lived account does in its room: a message, a file up and down. */
    private void churnWork(final Http user, final String circleId) {
        user.post("churn.chat", "/circles/" + circleId + "/features/chat/entries",
                Http.object().put("kind", "message").put("content", World.base64("{\"v\":1,\"text\":\"hello from a short-lived account\"}")));
        final long seed = random.nextLong();
        final int size = random.nextInt(1, 256 * 1024);
        final Http.Reply added = user.post("churn.data.add", "/data", Http.object().put("circleId", circleId).put("dataName", "churn-" + seed + ".bin"));
        if (added.ok()) {
            final String dataId = added.text("dataId");
            final byte[] bytes = VirtualUser.content(seed, size);
            if (user.bytes("churn.data.upload", "PUT", "/data/" + dataId + "/content", bytes, "application/octet-stream", Map.of(), Set.of(), true).ok()) {
                final Http.Reply down = user.bytes("churn.data.download", "GET", "/data/" + dataId + "/content", null, null, Map.of(), Set.of(), true);
                if (down.ok()) {
                    user.verdict("check.churn.content", java.util.Arrays.equals(down.body(), bytes), "the content of " + dataId + " differs");
                }
            }
        }
    }

    /** An invitation into a room, accepted with a passphrase of the invited; then both go again. */
    private void invitationCycle() {
        final long number = counter.incrementAndGet();
        final String circleId = createRoom(world.run + "-invite-room" + number, false);
        if (circleId == null) {
            return;
        }
        final String name = world.run + "-invited" + number;
        final Http.Reply invited = http.postPatiently("invite.create", "/members/inviteMember", asAdmin()
                .put("newAccountName", name).put("circleId", circleId).put("trustLevel", "WRITE"));
        if (invited.ok() && (invited.text("invitation") != null)) {
            final String passphrase = World.passphrase();
            try (Http user = new Http(world.url, world.metrics)) {
                final Http.Reply accepted = user.postPatiently("invite.accept", "/members/updateMember", Http.object().put("accountName", name)
                        .put("credential", invited.text("invitation")).put("credentialType", "INVITATION").put("newCredential", World.base64(passphrase)));
                if (accepted.ok()) {
                    final Http.Reply login = user.postPatiently("invite.login", "/members/login", Http.object().put("accountName", name).put("credential", World.base64(passphrase)));
                    if (login.ok()) {
                        user.session(login.text("session"));
                        user.get("invite.read", "/data?circleId=" + circleId + "&pageSize=10&pageNumber=1");
                    }
                }
            }
            final String memberId = invited.text("memberId");
            if (memberId != null) {
                deleteAccount("invite.user.delete", memberId);
            }
        }
        deleteRoom("churn.room.delete", circleId);
    }

    /** A room is made, renamed, its features switched, and deleted; over the resource or the older JSON API. */
    private void roomCycle(final boolean resource) {
        final String name = world.run + "-room-cycle" + counter.incrementAndGet();
        final String circleId;
        if (resource) {
            circleId = createRoom(name, true);
        } else {
            final Http.Reply created = http.post("room.create.json", "/circles/createCircle", http.sessionBody().put("circleName", name));
            circleId = created.ok() ? created.text("circleId") : null;
        }
        if (circleId == null) {
            return;
        }
        if (resource) {
            http.put("room.rename", "/circles/" + circleId, Http.object().put("circleName", name + "-renamed"));
            http.put("room.feature.switch", "/circles/" + circleId + "/features/chat", Http.object().put("state", "READONLY"));
            http.get("room.features", "/circles/" + circleId + "/features");
            http.delete("room.feature.remove", "/circles/" + circleId + "/features/chat");
            deleteRoom("room.delete", circleId);
        } else {
            http.post("room.rename.json", "/circles/updateCircle", http.sessionBody().put("circleId", circleId).put("circleName", name + "-renamed"));
            deleteRoom("room.delete.json", circleId);
        }
    }

    private String createRoom(final String name, final boolean withChat) {
        final Http.Reply created = http.post("room.create", "/circles", Http.object().put("circleName", name));
        if (!created.ok()) {
            return null;
        }
        final String circleId = created.text("circleId");
        if (withChat) {
            http.put("room.feature.on", "/circles/" + circleId + "/features/chat", Http.object().put("state", "ON"));
        }
        return circleId;
    }

    private void dataTypeCycle() {
        final long number = counter.incrementAndGet();
        final String name = world.run + "-type" + number;
        http.put("datatype.save", "/dataTypes/" + name, Http.object().put("type", "application/x-load-" + number));
        http.get("datatype.list", "/dataTypes");
        http.delete("datatype.delete", "/dataTypes/" + name);
    }

    /** A feature of the test's own is offered and withdrawn again; it isn't in any room. */
    private void featureCycle() {
        final String name = "ld" + Long.toString(counter.incrementAndGet(), 36);
        final String declaration = world.declarations.get("calendar").replace("\"calendar\"", "\"" + name + "\"");
        http.put("feature.offer", "/features/" + name, Http.object().put("declaration", declaration));
        http.get("feature.list", "/features");
        http.delete("feature.withdraw", "/features/" + name);
    }

    /** A status key is made, the status read with it as a monitor would, and the key withdrawn. */
    private void statusKeyCycle() {
        final String label = world.run + "-key" + counter.incrementAndGet();
        final Http.Reply created = http.post("status.key.create", "/status/keys", Http.object().put("label", label));
        if (created.ok()) {
            try (Http monitor = new Http(world.url, world.metrics)) {
                monitor.session(created.text("key"));
                monitor.get("status.with.key", "/status");
            }
            http.get("status.key.list", "/status/keys");
            http.delete("status.key.withdraw", "/status/keys/" + Http.query(label));
        }
    }

    /** The sanity check of the stored data, at most once a minute. */
    private void sanity() {
        if ((System.nanoTime() - lastSanity) > 60_000_000_000L) {
            lastSanity = System.nanoTime();
            http.post("admin.sanitized", "/sanitized", http.sessionBody());
        }
    }

    // =========================================================================
    // The stone's own view of the load
    // =========================================================================

    /**
     * Reads the samples of the load which the stone took since the last
     * read (GET /status?since=), and keeps them for the report.
     */
    void sampleStatus() {
        final Http.Reply reply = http.get("admin.status", "/status" + ((lastSequence > 0) ? "?since=" + lastSequence : ""));
        if (reply.ok()) {
            for (final JsonNode sample : reply.json().path("load").path("samples")) {
                final long sequence = sample.path("sequence").asLong();
                if (sequence > lastSequence) {
                    lastSequence = sequence;
                    status.add(sample);
                }
            }
        }
    }

    /**
     * Has the stone gather its inventory every minute, which includes the
     * comparison of each Circle's stored bytes with its parts: so it runs
     * during the load, and once more after it ({@link #checkStoredBytes}).
     */
    void inventoryEveryMinute() {
        final Http.Reply reply = http.postPatiently("admin.settings.inventory", "/settings", asAdmin()
                .set("settings", Http.object().put("eds.status.inventory.interval.minutes", "1")));
        if (!reply.ok()) {
            throw new IllegalStateException("The inventory couldn't be set to every minute: " + reply.describe());
        }
    }

    /**
     * The check after the load: the stone's stored bytes must equal the parts of
     * its objects. It waits for an inventory sample taken after the
     * load, and fails if that one, or any earlier sample, tells of a Circle
     * which differs.
     *
     * @param wait How long to wait for a sample after the load
     */
    // The wait is a poll of a test client against the stone's own sample interval, not a wait inside the code under test.
    @SuppressWarnings("java:S2925")
    void checkStoredBytes(final Duration wait) {
        final long before = latestInventory(inventorySamples());
        final long deadline = System.nanoTime() + wait.toNanos();
        JsonNode samples = inventorySamples();
        while ((latestInventory(samples) <= before) && (System.nanoTime() < deadline)) {
            try {
                Thread.sleep(2000);
            } catch (InterruptedException _) {
                // Stopped before a sample after the load was seen: the check did not happen, and that is a failure,
                // not a verdict on the older samples.
                Thread.currentThread().interrupt();
                http.verdict("final.check.storedbytes", false, "interrupted while waiting for an inventory sample after the load");
                return;
            }
            samples = inventorySamples();
        }
        final StoredBytesCheck check = judgeStoredBytes(samples, before);
        http.verdict("final.check.storedbytes", check.good(), check.detail());
    }

    private JsonNode inventorySamples() {
        final Http.Reply reply = http.get("admin.inventory", "/status?history=true");
        return reply.ok() ? reply.json().path("inventory").path("samples") : null;
    }

    private static long latestInventory(final JsonNode samples) {
        long latest = -1;
        if (samples != null) {
            for (final JsonNode sample : samples) {
                latest = Math.max(latest, sample.path("sequence").asLong(-1));
            }
        }
        return latest;
    }

    /** What the check of the stored bytes found. */
    record StoredBytesCheck(boolean good, String detail) {
    }

    /**
     * Judges the inventory samples: good only if there is one taken after the
     * load (a sequence above {@code before}), every sample tells the number
     * of Circles whose stored bytes differ, and none of them is above 0.
     *
     * @param samples The samples of the inventory, null if they couldn't be read
     * @param before  The latest sequence there was when the load ended
     * @return The verdict, and what it says
     */
    static StoredBytesCheck judgeStoredBytes(final JsonNode samples, final long before) {
        if ((samples == null) || samples.isEmpty()) {
            return new StoredBytesCheck(false, "The inventory couldn't be read, so the stored bytes were not compared.");
        }
        double worst = 0;
        int told = 0;
        int count = 0;
        for (final JsonNode sample : samples) {
            count++;
            final JsonNode drift = sample.path("values").path("storedBytesDrift");
            if (drift.isNumber()) {
                told++;
                worst = Math.max(worst, drift.asDouble());
            }
        }
        if (told < count) {
            return new StoredBytesCheck(false, "Only " + told + " of " + count + " inventory samples tell the drift of the stored bytes.");
        }
        if (worst > 0) {
            return new StoredBytesCheck(false, "The stored bytes of up to " + (long) worst + " Circles differ from the parts of their objects ("
                    + count + " samples; the stone's log says which).");
        }
        if (latestInventory(samples) <= before) {
            return new StoredBytesCheck(false, "No inventory sample was taken after the load, so the end state was not compared (" + count + " samples).");
        }
        return new StoredBytesCheck(true, "The stored bytes equal the parts of the objects in all " + count + " samples, the last taken after the load.");
    }

    /** The stone's own samples of the load, as it gave them. */
    List<JsonNode> samples() {
        return List.copyOf(status);
    }

    /** The samples as a table: what the stone measured itself, per interval. */
    List<String> status() {
        final List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "%-8s %9s %7s %9s %9s %7s %7s %6s %6s %9s %8s", "time", "requests", "failed", "mean ms", "max ms",
                "sockets", "users", "cpu %", "load", "heap MiB", "threads"));
        for (final JsonNode sample : status) {
            final JsonNode values = sample.path("values");
            final String time = sample.path("time").asText();
            lines.add(String.format(Locale.ROOT, "%-8s %9.0f %7.0f %9.1f %9.1f %7.0f %7.0f %6.0f %6.1f %9.0f %8.0f",
                    (time.length() >= 19) ? time.substring(11, 19) : time,
                    values.path("requests").asDouble(), values.path("failed").asDouble(), values.path("requestMillis").asDouble(),
                    values.path("requestMillisMax").asDouble(), values.path("connections").asDouble(), values.path("accounts").asDouble(),
                    values.path("processShare").asDouble() * 100, values.path("systemLoad").asDouble(),
                    values.path("memoryUsed").asDouble() / 1048576.0, values.path("threads").asDouble()));
        }
        return lines;
    }

    // The pause between the cycles is the administrator's think time, not a wait for a condition.
    @SuppressWarnings("java:S2925")
    private static void pause(final long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        }
    }
}
