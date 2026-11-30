// SSRF guards shared by the link-preview fetchers (og.ts, oembed.ts,
// unfurl-vendor.ts). Kept in its own module so those three do not import each
// other in a cycle.

import * as dns from "node:dns";
// Only the Agent, for its connect-time lookup hook: requests still go through the
// global fetch. Checked against the Node 20 runtime fetch as well as Node 24.
// eslint-disable-next-line no-restricted-imports
import { Agent } from "undici";

// ---------------------------------------------------------------------------
// SSRF — pure IP classifier (no I/O)
// ---------------------------------------------------------------------------

/**
 * Returns true if the given canonical IP string (IPv4 dotted-decimal or IPv6
 * expanded/compressed) resolves to a private, loopback, link-local, CGNAT,
 * metadata, or otherwise non-routable address. Pure function — no DNS call.
 *
 * Covers:
 *  - RFC 1918: 10/8, 172.16/12, 192.168/16
 *  - Loopback: 127.0.0.0/8, ::1
 *  - Link-local + cloud metadata: 169.254.0.0/16, fe80::/10
 *  - CGNAT: 100.64.0.0/10
 *  - IANA "this network": 0.0.0.0/8
 *  - IPv6 unspecified: ::
 *  - IPv6 ULA: fc00::/7
 *  - GCP internal IPv6 metadata: fd00:ec2::254 (exact)
 *  - IPv4-mapped IPv6 hex form: ::ffff:HHHH:HHHH (reconstructed + re-classified)
 *
 * The IPv4-mapped form `::ffff:a9fe:a9fe` encodes 169.254.169.254 (metadata);
 * Node normalises resolved IPs to this form, which a naive string check misses.
 * (Real advisory class: GHSA-vrcj-hv2q-c58m, LibreChat PR #12130.)
 */
export function isPrivateIp(ip: string): boolean {
  const s = ip.toLowerCase().trim();

  // IPv4 dotted-decimal
  const ipv4 = s.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (ipv4) {
    const [a, b] = [Number(ipv4[1]), Number(ipv4[2])];
    if (a === 0) return true;                        // 0.0.0.0/8 (this network)
    if (a === 10) return true;                       // 10.0.0.0/8
    if (a === 100 && b >= 64 && b <= 127) return true; // 100.64.0.0/10 CGNAT
    if (a === 127) return true;                      // 127.0.0.0/8 loopback
    if (a === 169 && b === 254) return true;         // 169.254.0.0/16 link-local + metadata
    if (a === 172 && b >= 16 && b <= 31) return true; // 172.16.0.0/12
    if (a === 192 && b === 168) return true;         // 192.168.0.0/16
    return false;
  }

  // IPv6: strip optional brackets
  const raw = s.startsWith("[") && s.endsWith("]") ? s.slice(1, -1) : s;

  // IPv4-mapped IPv6 hex form: ::ffff:HHHH:HHHH
  // Node dns.promises.lookup returns this form for IPv4-mapped addresses.
  // e.g. ::ffff:a9fe:a9fe maps to 169.254.254.254 — each 16-bit group is two octets.
  const mapped = raw.match(/^::ffff:([0-9a-f]{1,4}):([0-9a-f]{1,4})$/i);
  if (mapped) {
    const hi = parseInt(mapped[1], 16);
    const lo = parseInt(mapped[2], 16);
    const a = (hi >> 8) & 0xff;
    const b = hi & 0xff;
    const c = (lo >> 8) & 0xff;
    const d = lo & 0xff;
    // Reconstruct dotted-decimal and re-classify
    return isPrivateIp(`${a}.${b}.${c}.${d}`);
  }

  // IPv4-mapped in dotted notation: ::ffff:1.2.3.4
  const mappedDotted = raw.match(/^::ffff:(\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3})$/i);
  if (mappedDotted) {
    return isPrivateIp(mappedDotted[1]);
  }

  // IPv6 named addresses
  if (raw === "::" || raw === "::1") return true;        // unspecified + loopback

  // GCP internal IPv6 metadata endpoint (exact)
  if (raw === "fd00:ec2::254") return true;

  // Parse first 16-bit group for range classification
  const parts = raw.split(":");
  if (parts.length >= 1) {
    const first = parseInt(parts[0] || "0", 16);
    if (isNaN(first)) return false;
    // fc00::/7 — ULA (fc00 and fd00 prefixes, bits 7 downwards)
    if ((first & 0xfe00) === 0xfc00) return true;
    // fe80::/10 — link-local
    if ((first & 0xffc0) === 0xfe80) return true;
  }

  return false;
}

// ---------------------------------------------------------------------------
// SSRF — async host gate (injectable lookup for testability)
// ---------------------------------------------------------------------------

/** DNS lookup function signature — matches dns.promises.lookup with {all:true}. */
export type DnsLookupAll = (
  hostname: string,
  opts: { all: true },
) => Promise<Array<{ address: string; family: number }>>;

/**
 * Resolve [host] via DNS and reject (throw) if any returned address is private.
 * For a bare IP-literal host, DNS is skipped and the literal is validated directly.
 * Throws a tagged Error({ message: "unsafe_host" }) on failure.
 *
 * Injectable [lookup] defaults to dns.promises.lookup so tests can pass a fake
 * without jest.mock("node:dns").
 */
export async function resolveAndValidateHost(
  host: string,
  lookup: DnsLookupAll = dns.promises.lookup as DnsLookupAll,
): Promise<void> {
  // Strip brackets from IPv6 literals (URL.hostname includes them)
  const bare = host.startsWith("[") && host.endsWith("]") ? host.slice(1, -1) : host;

  // If it looks like an IPv4 or IPv6 literal, validate directly without DNS.
  // IPv6 literals must contain a colon to avoid misclassifying short hex-only
  // hostnames (e.g. "dead" or "beef") as IPv6 addresses.
  const isIpLiteral =
    /^(\d{1,3}\.){3}\d{1,3}$/.test(bare) || // IPv4
    (/^[0-9a-f:]+$/i.test(bare) && bare.includes(":")); // IPv6 (requires colon)

  if (isIpLiteral) {
    if (isPrivateIp(bare)) {
      throw new Error("unsafe_host");
    }
    return;
  }

  // Hostname — resolve all addresses and check each one
  let addresses: Array<{ address: string; family: number }>;
  try {
    addresses = await lookup(bare, { all: true });
  } catch {
    // DNS failure — treat as unsafe (can't confirm it's public)
    throw new Error("unsafe_host");
  }
  for (const { address } of addresses) {
    if (isPrivateIp(address)) {
      throw new Error("unsafe_host");
    }
  }
}

// ---------------------------------------------------------------------------
// SSRF — per-hop gate
// ---------------------------------------------------------------------------

/**
 * Validate a single URL for safety before fetching it.
 * Rejects: non-http(s) scheme, userinfo (credentials in URL), unsafe host.
 * Throws a tagged Error({ message: "unsafe_url" | "unsafe_host" }) on failure.
 *
 * Exported so that oembed.ts (which must validate every oEmbed endpoint URL
 * and discovered href) can reuse the same DNS-backed gate without duplicating
 * the SSRF logic.
 *
 * DNS TOCTOU residual: DNS validation precedes TCP connect, so a TTL=0 rebind
 * is theoretically possible between the DNS check here and the actual TCP
 * connection made by the fetch runtime. The deployment-level mitigation is VPC
 * egress deny rules on the Cloud Function's VPC connector, which block outbound
 * connections to RFC-1918 / link-local ranges at the network layer regardless
 * of what the fetch runtime resolves. Do not remove or bypass this check —
 * defense-in-depth requires both layers.
 */
export async function assertSafeHop(
  url: URL,
  lookup: DnsLookupAll,
  deadline?: number,
): Promise<void> {
  if (url.protocol !== "http:" && url.protocol !== "https:") {
    throw new Error("unsafe_url");
  }
  // Reject embedded credentials (user:pass@host) — a common SSRF smuggling vector
  if (url.username || url.password) {
    throw new Error("unsafe_url");
  }
  // isSafePublicUrl literal checks (internal hostnames / obvious private names)
  if (!isSafePublicUrl(url.href)) {
    throw new Error("unsafe_url");
  }
  // DNS resolution check — catches public hostnames that resolve to private IPs.
  // Race against the remaining budget so a slow DNS call cannot blow the total wall-clock.
  if (deadline !== undefined) {
    const remaining = deadline - Date.now();
    if (remaining <= 0) throw new Error("deadline_exceeded");
    const timeoutError = new Error("deadline_exceeded");
    let timeoutId: ReturnType<typeof setTimeout>;
    const timeoutPromise = new Promise<never>((_, reject) => {
      timeoutId = setTimeout(() => reject(timeoutError), remaining);
    });
    try {
      await Promise.race([resolveAndValidateHost(url.hostname, lookup), timeoutPromise]);
    } finally {
      clearTimeout(timeoutId!);
    }
  } else {
    await resolveAndValidateHost(url.hostname, lookup);
  }
}

// ---------------------------------------------------------------------------
// Public SSRF pre-filter (unchanged interface — now a component of assertSafeHop)
// ---------------------------------------------------------------------------

/**
 * Reject non-http(s) URLs and hosts that resolve to private / loopback /
 * link-local / cloud-metadata space. A literal-IP host in a private range, or
 * an obvious internal name (localhost, *.local, *.internal), is dropped before
 * any network call. Best-effort on hostnames: DNS-rebinding is caught by
 * resolveAndValidateHost which is called on every hop in fetchHtmlCapped.
 */
export function isSafePublicUrl(rawUrl: string): boolean {
  let parsed: URL;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return false;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return false;

  const host = parsed.hostname.toLowerCase();
  if (host === "localhost" || host.endsWith(".localhost")) return false;
  if (host.endsWith(".local") || host.endsWith(".internal")) return false;

  // IPv6 loopback / unspecified.
  if (host === "::1" || host === "[::1]" || host === "::" || host === "[::]") return false;

  // IPv4 literal in a private / loopback / link-local range.
  const ipv4 = host.match(/^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$/);
  if (ipv4) {
    const [a, b] = [Number(ipv4[1]), Number(ipv4[2])];
    if (a === 10) return false; // 10.0.0.0/8
    if (a === 100 && b >= 64 && b <= 127) return false; // 100.64.0.0/10 CGNAT
    if (a === 127) return false; // loopback
    if (a === 0) return false; // 0.0.0.0/8
    if (a === 169 && b === 254) return false; // link-local + 169.254.169.254 metadata
    if (a === 172 && b >= 16 && b <= 31) return false; // 172.16.0.0/12
    if (a === 192 && b === 168) return false; // 192.168.0.0/16
  }
  return true;
}

// ---------------------------------------------------------------------------
// Connect-time pinning (DNS rebinding)
// ---------------------------------------------------------------------------

type LookupCallback = (
  err: (Error & { code?: string }) | null,
  address: string | dns.LookupAddress[],
  family?: number,
) => void;

/**
 * The lookup the socket itself uses. assertSafeHop resolves the host before the
 * fetch, but fetch resolves it again to connect, so a rebinding host could
 * answer public first and private second. Checking the address the socket is
 * about to connect to closes that gap.
 */
export function safeConnectLookup(
  hostname: string,
  options: dns.LookupOptions,
  callback: LookupCallback,
): void {
  dns.lookup(hostname, { ...options }, (err, address, family) => {
    if (err) return callback(err, address as string, family);
    const list: dns.LookupAddress[] = Array.isArray(address)
      ? address
      : [{ address: address as string, family: family ?? 4 }];
    if (list.length === 0 || list.some((a) => isPrivateIp(a.address))) {
      return callback(Object.assign(new Error("unsafe_host"), { code: "EUNSAFEHOST" }), "", 0);
    }
    callback(null, address, family);
  });
}

/** Dispatcher for user-controlled fetches: every connection passes safeConnectLookup. */
export const pinnedDispatcher = new Agent({ connect: { lookup: safeConnectLookup } });
