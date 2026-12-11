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
package net.haugr.eds.core.source;

import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * <p>The reverse proxies which the stone trusts to tell where a request comes
 * from ({@code eds.proxy.trusted}, {@code EDS_TRUSTED_PROXIES}): a list of
 * addresses and CIDR ranges, IPv4 or IPv6, separated by commas or blanks,
 * e.g. {@code 10.0.0.5, 192.168.0.0/24, fd00::/8}. The list is empty by
 * default, and trusts nothing: the source of a request is then the address of
 * its connection, and an {@code X-Forwarded-For} header, which anybody can send,
 * is never read.</p>
 *
 * <p>If the connection comes from a trusted proxy, the source is the client
 * which the header names: the addresses are read from the right, the end the
 * proxies write to, and the first which is not a trusted proxy is the client;
 * what is written left of it was sent by the client and is not looked at. A
 * header which has an entry that is no address makes the source the proxy
 * itself, so a request cannot choose its source by writing nonsense. Only
 * literal addresses are accepted, a name is never looked up.</p>
 *
 * <p>The word {@value #LOCAL} stands for the addresses of the stone's own
 * network interfaces, as they are when the list is read, and loopback: a
 * proxy on the same host. In a rootless container (Podman with pasta, the
 * default of Podman 5) the connections of a proxy on the host don't come
 * from 127.0.0.1 but from the host's own address, which the interface of the
 * container has as well; {@value #LOCAL} names it wherever the stone runs.
 * Nobody elsewhere can open a connection from one of these addresses, but
 * every process of the host can, of every user: the stone can't tell the
 * proxy from them, and trusts each to name the client. So {@value #LOCAL}
 * (or a loopback address) is only for a host whose users and services are
 * all trusted; {@link #trustsThisHost()} tells it, and the stone warns at its
 * start. Nothing trusts it by default.</p>
 *
 * <p>An IPv6 source is the /64 network of the address, as a single customer
 * holds one at least; an IPv4-mapped IPv6 address is the IPv4 address.</p>
 *
 * @author Kim Jensen
 * @since EDS 2.0
 */
public final class TrustedProxies {

    /** The source of a request whose connection has no address which can be told (e.g. a socket file). */
    public static final String UNKNOWN = "unknown";
    /** How many addresses of the header are read, counted from the right. */
    static final int MAX_HOPS = 32;
    private static final Pattern SEPARATORS = Pattern.compile("[,\\s]+");
    private static final Pattern LITERAL = Pattern.compile("[0-9a-fA-F:.]+");
    private static final Pattern DOTTED = Pattern.compile("\\d{1,3}(\\.\\d{1,3}){3}");
    private static final Pattern PREFIX = Pattern.compile("\\d{1,3}");
    private static final byte[] NOT_AN_ADDRESS = new byte[0];
    private static final int IPV4 = 4;
    private static final int IPV6 = 16;
    private static final int IPV6_PREFIX_BYTES = 8;
    private static final int BYTE_BITS = 8;
    private static final int MAPPED_ZEROS = 10;
    private static final int BYTE_MASK = 0xFF;

    /** The entry of the list which stands for the addresses of the stone's own interfaces. */
    public static final String LOCAL = "local";
    private static final byte[] LOOPBACK4 = { 127, 0, 0, 0 };
    private static final int LOOPBACK4_PREFIX = 8;

    private static final byte[] LOOPBACK6 = { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1 };

    private static final Network LOOPBACK = new Network(LOOPBACK4, LOOPBACK4_PREFIX);
    private static final TrustedProxies NONE = new TrustedProxies(List.of(), false);

    /** One address or range. */
    private static final class Network {
        private final byte[] address;
        private final int prefix;

        Network(final byte[] address, final int prefix) {
            this.address = address.clone();
            this.prefix = prefix;
        }

        boolean contains(final byte[] other) {
            if (other.length != address.length) {
                return false;
            }
            final int whole = prefix / BYTE_BITS;
            for (int i = 0; i < whole; i++) {
                if (address[i] != other[i]) {
                    return false;
                }
            }
            final int rest = prefix % BYTE_BITS;
            if (rest == 0) {
                return true;
            }
            final int mask = (BYTE_MASK << (BYTE_BITS - rest)) & BYTE_MASK;

            return (address[whole] & mask) == (other[whole] & mask);
        }
    }

    private final List<Network> networks;
    private final boolean thisHost;

    private TrustedProxies(final List<Network> networks, final boolean thisHost) {
        this.networks = networks;
        this.thisHost = thisHost;
    }

    /**
     * Trusts nobody.
     *
     * @return The empty list
     */
    public static TrustedProxies none() {
        return NONE;
    }

    /**
     * Reads the list of the setting.
     *
     * @param list Addresses and CIDR ranges, separated by commas or blanks; null or blank for none
     * @return The proxies
     * @throws IllegalArgumentException naming the entry which is no address or range
     */
    public static TrustedProxies parse(final String list) {
        return parse(list, TrustedProxies::interfaceAddresses);
    }

    /**
     * Reads the list of the setting, with the addresses which {@value #LOCAL}
     * stands for from the given supplier.
     *
     * @param list  Addresses and CIDR ranges, separated by commas or blanks; null or blank for none
     * @param local The addresses of the stone's own interfaces
     * @return The proxies
     * @throws IllegalArgumentException naming the entry which is no address or range
     */
    static TrustedProxies parse(final String list, final Supplier<List<InetAddress>> local) {
        if ((list == null) || list.isBlank()) {
            return NONE;
        }
        final List<Network> found = new ArrayList<>();
        boolean thisHost = false;
        for (final String entry : SEPARATORS.split(list.trim())) {
            if (LOCAL.equalsIgnoreCase(entry)) {
                thisHost = true;
                found.add(new Network(LOOPBACK4, LOOPBACK4_PREFIX));
                for (final InetAddress address : local.get()) {
                    final byte[] bytes = plain(address.getAddress());
                    found.add(new Network(bytes, bytes.length * BYTE_BITS));
                }
            } else {
                found.add(network(entry));
            }
        }

        for (final Network network : found) {
            thisHost |= LOOPBACK.contains(network.address) || network.contains(LOOPBACK4) || network.contains(LOOPBACK6);
        }

        return new TrustedProxies(List.copyOf(found), thisHost);
    }

    private static Network network(final String entry) {
        final int slash = entry.indexOf('/');
        final String text = (slash < 0) ? entry : entry.substring(0, slash);
        final byte[] address = bytes(text);
        if (address.length == 0) {
            throw new IllegalArgumentException("'" + entry + "' is no IP address or CIDR range; names are not looked up, give the address.");
        }
        if (slash < 0) {
            return new Network(address, address.length * BYTE_BITS);
        }
        final int prefix = prefix(entry.substring(slash + 1), address.length * BYTE_BITS);
        if (prefix < 0) {
            throw new IllegalArgumentException("'" + entry + "' has a prefix length which is no number from 0 to " + (address.length * BYTE_BITS) + '.');
        }

        return new Network(address, prefix);
    }

    /**
     * The addresses of the interfaces of this host, or of the container,
     * and loopback.
     *
     * @return The addresses
     * @throws IllegalArgumentException if they can't be read
     */
    static List<InetAddress> interfaceAddresses() {
        final List<InetAddress> addresses = new ArrayList<>();
        try {
            final Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while ((interfaces != null) && interfaces.hasMoreElements()) {
                addresses.addAll(Collections.list(interfaces.nextElement().getInetAddresses()));
            }
        } catch (SocketException e) {
            throw new IllegalArgumentException("The addresses of the network interfaces, which '" + LOCAL + "' stands for, can't be read.", e);
        }
        addresses.add(InetAddress.getLoopbackAddress());

        return addresses;
    }

    private static int prefix(final String text, final int max) {
        if (!PREFIX.matcher(text).matches()) {
            return -1;
        }
        final int prefix = Integer.parseInt(text);

        return (prefix <= max) ? prefix : -1;
    }

    /**
     * Whether every process of the stone's host is trusted to name the
     * client: the list holds {@value #LOCAL}, or a loopback address.
     *
     * @return True if so
     */
    public boolean trustsThisHost() {
        return thisHost;
    }

    /**
     * Whether no proxy is trusted.
     *
     * @return True if the list is empty
     */
    public boolean isEmpty() {
        return networks.isEmpty();
    }

    /**
     * Whether the address is one of the trusted proxies.
     *
     * @param address A literal IP address
     * @return True if it is trusted; false also for what is no address
     */
    public boolean trusts(final String address) {
        final byte[] bytes = bytes(address);

        return (bytes.length > 0) && trusts(bytes);
    }

    private boolean trusts(final byte[] address) {
        for (final Network network : networks) {
            if (network.contains(address)) {
                return true;
            }
        }

        return false;
    }

    /**
     * The source of a request.
     *
     * @param remote    The address of the connection
     * @param forwarded The values of the {@code X-Forwarded-For} headers of the request, in the order they came; null or empty for none
     * @return The source: the connection's, unless it is a trusted proxy, then the client it names
     */
    public String sourceOf(final String remote, final List<String> forwarded) {
        final byte[] connection = bytes(remote);
        if (connection.length == 0) {
            return UNKNOWN;
        }
        if (networks.isEmpty() || (forwarded == null) || forwarded.isEmpty() || !trusts(connection)) {
            return key(connection);
        }
        final List<String> hops = new ArrayList<>();
        for (final String value : forwarded) {
            if (value != null) {
                for (final String hop : value.split(",")) {
                    hops.add(hop.trim());
                }
            }
        }
        final int stop = Math.max(0, hops.size() - MAX_HOPS);
        for (int i = hops.size() - 1; i >= stop; i--) {
            final byte[] hop = bytes(hops.get(i));
            if (hop.length == 0) {
                // Not an address: the proxy cannot be believed, it is the source.
                return key(connection);
            }
            if (!trusts(hop)) {
                return key(hop);
            }
        }

        return key(connection);
    }

    /**
     * The key of an address, by which a source is kept: the IPv4 address, or
     * the /64 network of an IPv6 address.
     *
     * @param address A literal IP address
     * @return The key, {@link #UNKNOWN} if it is no address
     */
    public static String key(final String address) {
        final byte[] bytes = bytes(address);

        return (bytes.length > 0) ? key(bytes) : UNKNOWN;
    }

    private static String key(final byte[] address) {
        final StringBuilder key = new StringBuilder();
        if (address.length == IPV4) {
            for (int i = 0; i < IPV4; i++) {
                key.append(i == 0 ? "" : ".").append(address[i] & BYTE_MASK);
            }
            return key.toString();
        }
        for (int i = 0; i < IPV6_PREFIX_BYTES; i += 2) {
            key.append(String.format("%02x%02x", address[i] & BYTE_MASK, address[i + 1] & BYTE_MASK)).append(':');
        }

        return key.append(":/64").toString();
    }

    /** The bytes of a literal address, 4 for IPv4 (also when it came IPv4-mapped), 16 for IPv6; none if it is no address. */
    private static byte[] bytes(final String address) {
        if (address == null) {
            return NOT_AN_ADDRESS;
        }
        String text = address.trim();
        final int zone = text.indexOf('%');
        if (zone >= 0) {
            text = text.substring(0, zone);
        }
        // IPv4 only as four numbers: the shorter forms of the platform ("10.1") are other addresses than they look.
        final boolean v6 = text.indexOf(':') >= 0;
        if (text.isEmpty() || !LITERAL.matcher(text).matches() || (!v6 && !DOTTED.matcher(text).matches())) {
            return NOT_AN_ADDRESS;
        }
        try {
            final byte[] bytes = InetAddress.ofLiteral(text).getAddress();
            return plain(bytes);
        } catch (IllegalArgumentException _) {
            return NOT_AN_ADDRESS;
        }
    }

    /** An IPv4-mapped IPv6 address as the IPv4 address, any other as it is. */
    private static byte[] plain(final byte[] bytes) {
        return mapped(bytes) ? Arrays.copyOfRange(bytes, IPV6 - IPV4, IPV6) : bytes;
    }

    private static boolean mapped(final byte[] bytes) {
        if (bytes.length != IPV6) {
            return false;
        }
        for (int i = 0; i < MAPPED_ZEROS; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }

        return ((bytes[MAPPED_ZEROS] & BYTE_MASK) == BYTE_MASK) && ((bytes[MAPPED_ZEROS + 1] & BYTE_MASK) == BYTE_MASK);
    }
}
