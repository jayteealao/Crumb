// Server-side OpenGraph fetch for link-preview enrichment.
//
// X v2's own `entities.urls[].{title,description,images}` enrichment fields are
// Enterprise/Gnip-gated and unreliable on Basic/Pro, so preview richness comes
// from us fetching the destination page's `og:`/`twitter:` meta tags. This is a
// best-effort call: ANY failure (timeout, non-2xx, unparseable, blocked host)
// resolves to `{}`, and the caller still writes the URL-only row so a link
// always renders a preview (a themed URL chip when metadata is absent).
//
// SECURITY (SSRF): this fetches arbitrary user-content URLs. [isSafePublicUrl]
// rejects non-http(s) schemes and private/loopback/link-local/metadata hosts
// before the fetch. HTTP 3xx redirects are followed with a bounded manual loop
// that re-validates EVERY hop (scheme, userinfo, and resolved IP) to prevent
// SSRF via redirect: a public URL that 301-redirects to an internal/metadata
// address is blocked when the redirect target's host is validated.

import * as dns from "node:dns";
import { logger } from "firebase-functions/v2";
import { assertSafeHop, isSafePublicUrl, pinnedDispatcher, type DnsLookupAll } from "./ssrf";
import ogs from "open-graph-scraper";
// The SSRF guards live in ./ssrf (shared with the oEmbed and vendor modules,
// which og.ts imports); re-exported here for existing callers.
export { isPrivateIp, resolveAndValidateHost, assertSafeHop, isSafePublicUrl } from "./ssrf";
export type { DnsLookupAll } from "./ssrf";
import { matchProvider, discoverOembedLink, fetchOembed } from "./oembed";
import { resolveViaUnfurl } from "./unfurl-vendor";

export interface OpenGraphData {
  title?: string;
  description?: string;
  image?: string;
}

/**
 * Outcome tag for per-reason enrichment observability.
 * - `rich`            — both title and image resolved
 * - `title_only`      — title resolved, no image
 * - `image_only`      — image resolved, no title
 * - `no_meta`         — fetch succeeded but no title or image found (inherent static ceiling)
 * - `redirect_blocked`— (legacy) fetch aborted because the URL issued a redirect (SSRF guard);
 *                       kept in the union for log back-compat — never emitted by current impl;
 *                       retained because historical log entries reference this value
 * - `too_many_redirects` — redirect chain exceeded MAX_REDIRECT_HOPS
 * - `http_4xx`        — server returned 4xx (bot-block, gone, etc.)
 * - `non_html`        — content-type is not HTML
 * - `timeout`         — fetch timed out
 * - `unsafe_url`      — SSRF guard rejected the URL before fetch
 * - `error`           — any other failure
 */
export type OgOutcomeTag =
  | "rich"
  | "title_only"
  | "image_only"
  | "no_meta"
  | "redirect_blocked" // never emitted by current impl; retained for log back-compat
  | "too_many_redirects"
  | "http_4xx"
  | "non_html"
  | "timeout"
  | "unsafe_url"
  | "error";

export interface OpenGraphResult extends OpenGraphData {
  /** Structured outcome for logging. Always present. */
  outcome: OgOutcomeTag;
}

const FETCH_TIMEOUT_MS = 8_000; // bumped from 5s → 8s to accommodate slow sites (triage)
// Total wall-clock budget for one fetchHtmlCapped call (including retries).
// Kept under enrichTweetLinks's 30 s with headroom for caller overhead.
const TOTAL_BUDGET_MS = 24_000;
// A realistic browser UA reduces HTTP 403 bot-blocks from sites that filter on
// the user-agent string (measured at ~13% of fetch failures in the RCA sample).
// Pinned to a frozen Chrome/131 string so it stays predictable across deploys.
const USER_AGENT =
  "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
// Alternate UA for the bot-block retry (triage bucket: http_4xx ~10.6%).
// Some sites 403 on Chrome UA but pass curl/wget-style agents — a different UA
// profile on a single retry recovers a fraction of that bucket.
const ALT_USER_AGENT = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)";
const ALT_ACCEPT = "text/html,application/xhtml+xml,*/*;q=0.8";
// Cap the bytes we read per page. OpenGraph/Twitter-card meta tags live in
// <head>, near the top of the document, so 512 KB is ample. Without this bound,
// open-graph-scraper buffers the FULL response body — a handful of multi-MB
// pages fetched concurrently exhausts the function heap (observed: 512 MiB OOM
// during the bulk link backfill). Streaming + a hard byte cap keeps peak memory
// bounded regardless of page size. (SUP-4 / PERF-5.)
const MAX_HTML_BYTES = 512 * 1024;
// Maximum redirect hops before giving up. Five is what most browsers allow;
// chains longer than this are unusual in legitimate sites and a common infinite-
// redirect attack pattern.
const MAX_REDIRECT_HOPS = 5;

// ---------------------------------------------------------------------------
// Fetch helpers
// ---------------------------------------------------------------------------

/**
 * Fetch OpenGraph / Twitter-card metadata for [url]. Always resolves (never
 * rejects) — on any failure the returned object has `outcome` set to the
 * failure reason and no `title`/`image`. The caller still writes the URL-only
 * row; the `outcome` tag is used for structured observability logging so the
 * enrichment rate breakdown is visible in Cloud Logging.
 *
 * Source priority for `title`:  og:title → twitter:title → dc.title → <title> → JSON-LD name/headline
 * Source priority for `image`:  og:image → twitter:image → JSON-LD image → favicon (no_meta fallback)
 * Source for `description`:     og:description → twitter:description
 */
export async function fetchOpenGraph(
  url: string,
  lookup: DnsLookupAll = dns.promises.lookup as DnsLookupAll,
  vendorCallsRemaining: { remaining: number } = { remaining: 0 },
): Promise<OpenGraphResult> {
  if (!isSafePublicUrl(url)) return { outcome: "unsafe_url" };
  try {
    // Shared wall-clock deadline for the entire fetchOpenGraph call (registry,
    // HTML fetch, and optional discovery fallback all share this budget).
    const deadline = Date.now() + TOTAL_BUDGET_MS;

    // Registry-first: for known oEmbed providers (YouTube, Vimeo, Spotify,
    // SoundCloud, Flickr, TikTok), call the provider's own oEmbed endpoint
    // instead of fetching HTML — budget-neutral (HTML fetch is skipped).
    const oembedEndpoint = matchProvider(url);
    if (oembedEndpoint !== null) {
      const oembedResult = await fetchOembed(oembedEndpoint, lookup, deadline);
      if (oembedResult !== null) {
        const { title, image } = oembedResult;
        const out: OpenGraphResult = {
          outcome: title && image ? "rich" : title ? "title_only" : "image_only",
        };
        if (title) out.title = title;
        if (image) out.image = image;
        return out;
      }
      // oEmbed failed — fall through to HTML fetch as graceful fallback (AC3)
    }

    const fetched = await fetchHtmlCapped(url, lookup, 0, deadline);
    if (!fetched.html) {
      // Vendor fallback: for residual http_4xx links (bot-blocked / JS-gated),
      // call the hosted unfurl service as a last resort — only when the cap
      // allows a call and budget remains. The vendor is NEVER called on happy
      // paths (non-4xx outcomes) or when vendorCallsRemaining.remaining == 0
      // (default), keeping paid call volume strictly minimized.
      if (
        fetched.outcome === "http_4xx" &&
        vendorCallsRemaining.remaining > 0 &&
        deadline - Date.now() > 1_000
      ) {
        vendorCallsRemaining.remaining--;
        try {
          // IframelyAdapter reads IFRAMELY_BASE_URL from env and handles OIDC
          // auth internally. The ID token MUST NOT be included in any log payload.
          const vendorResult = await resolveViaUnfurl(url, lookup, deadline);
          if (vendorResult !== null) {
            const { title, image, description } = vendorResult;
            const out: OpenGraphResult = {
              outcome: title && image ? "rich" : title ? "title_only" : image ? "image_only" : "no_meta",
            };
            if (title) out.title = title;
            if (description) out.description = description;
            if (image) out.image = image;
            return out;
          }
        } catch (err) {
          // Secret Manager unavailable or vendor call failed — fall through to
          // the existing http_4xx outcome (best-effort, never throws to caller).
          // Logged with the host and error name only: never the URL or a token.
          logger.warn("og_vendor_fallback_failed", { host: hostOf(url), code: (err as Error)?.name });
        }
      }
      const failOutcome = fetched.outcome === "ok" ? "error" : fetched.outcome;
      return { outcome: failOutcome };
    }
    // Parse the already-fetched (size-bounded) HTML. open-graph-scraper v6.11
    // REJECTS a call that passes both `html` and `url` ("Must specify either
    // `url` or `html`, not both"), so pass `html` only — we have already fetched
    // the body ourselves (SSRF guard + byte cap) and do not want ogs to re-fetch.
    const { error, result } = await ogs({ html: fetched.html });
    if (error || !result) return { outcome: "error" };
    // ogs v6.11 result shape after extract → mediaSetup → fallback:
    //   ogTitle      — og:title meta, or <title>/<h1> fallback (populated when og:title is absent)
    //   twitterTitle — twitter:title meta
    //   dcTitle      — dc.title Dublin Core meta (often set when og:title is absent)
    //   ogDescription / twitterDescription — description meta
    //   ogImage[]    — assembled from og:image / og:image:secure_url / og:image:url, then <img> fallback
    //   twitterImage[] — assembled from twitter:image
    //   jsonLD[]     — parsed <script type="application/ld+json"> blocks; may carry name/headline/image
    const r = result as {
      ogTitle?: string;
      twitterTitle?: string;
      dcTitle?: string;
      ogDescription?: string;
      twitterDescription?: string;
      ogImage?: Array<{ url?: string }>;
      twitterImage?: Array<{ url?: string }>;
      jsonLD?: Array<Record<string, unknown>>;
    };
    // Pull title from structured fields first (og/twitter), then Dublin Core, then the first
    // JSON-LD block that advertises `name` or `headline` (WebPage, Article, etc.).
    // Note: ogs already populates ogTitle from <title> when og:title is absent (confirmed spike).
    const jsonLdTitle = r.jsonLD?.reduce<string | undefined>((found, ld) => {
      if (found) return found;
      const v = ld["name"] ?? ld["headline"];
      return typeof v === "string" && v.trim() ? v.trim() : undefined;
    }, undefined);
    // Pull image from JSON-LD `image` property when og/twitter images are absent.
    const jsonLdImage = r.jsonLD?.reduce<string | undefined>((found, ld) => {
      if (found) return found;
      const img = ld["image"];
      if (typeof img === "string" && img.trim()) return img.trim();
      if (Array.isArray(img) && typeof img[0] === "string") return img[0];
      if (img && typeof img === "object" && !Array.isArray(img)) {
        const imgUrl = (img as Record<string, unknown>)["url"];
        if (typeof imgUrl === "string" && imgUrl.trim()) return imgUrl.trim();
      }
      return undefined;
    }, undefined);
    const title = r.ogTitle ?? r.twitterTitle ?? r.dcTitle ?? jsonLdTitle;
    const description = r.ogDescription ?? r.twitterDescription;
    // Every candidate comes from attacker-controlled HTML and is loaded verbatim by the
    // Android client, so apply the same literal SSRF/scheme gate the favicon, oEmbed
    // thumbnail and vendor image paths already pass (no file://, content://, RFC1918…).
    // A candidate may be page-relative: resolve it against the final URL first.
    const safeImage = (candidate: string | undefined): string | undefined => {
      if (!candidate) return undefined;
      let resolved: string;
      try {
        resolved = new URL(candidate, fetched.finalUrl).href;
      } catch {
        return undefined;
      }
      return isSafePublicUrl(resolved) ? resolved : undefined;
    };
    let image =
      safeImage(r.ogImage?.[0]?.url) ?? safeImage(r.twitterImage?.[0]?.url) ?? safeImage(jsonLdImage);

    // no_meta favicon fallback: derive an icon from the favicon when no structured
    // image is available. Spike confirmed ogs already covers <title> → ogTitle, so
    // only favicon derivation is incremental value here. Extract from <link rel="icon">
    // in the fetched HTML, then fall back to /favicon.ico at the origin.
    if (!image) {
      image = extractFavicon(fetched.html, fetched.finalUrl);
    }

    // Discovery fallback: when the HTML parse yielded image_only or no_meta,
    // scan the buffered HTML for a <link rel="alternate" type="application/json+oembed">
    // endpoint and call it if budget remains. Promotes image_only → rich/title_only
    // and no_meta → rich/title_only/image_only when the site publishes oEmbed.
    // Minimum 1 000 ms headroom required to avoid spending the very last budget slice.
    if (!title && deadline - Date.now() > 1_000) {
      const discoveredHref = discoverOembedLink(fetched.html);
      if (discoveredHref) {
        // Resolve relative hrefs against the final page URL (handles relative paths)
        let resolvedHref: string;
        try {
          resolvedHref = new URL(discoveredHref, fetched.finalUrl ?? url).href;
        } catch {
          resolvedHref = discoveredHref;
        }
        const discovered = await fetchOembed(resolvedHref, lookup, deadline);
        if (discovered) {
          if (discovered.title) {
            // Promote: oEmbed title fills the gap; image from oEmbed or prior HTML parse
            const promotedImage = discovered.image ?? image;
            const out: OpenGraphResult = {
              outcome: discovered.title && promotedImage ? "rich" : "title_only",
            };
            out.title = discovered.title;
            if (description) out.description = description;
            if (promotedImage) out.image = promotedImage;
            return out;
          }
          // oEmbed returned image only — merge if we had no image from HTML
          if (discovered.image && !image) {
            image = discovered.image;
          }
        }
      }
    }

    const out: OpenGraphResult = {
      outcome: title && image ? "rich" : title ? "title_only" : image ? "image_only" : "no_meta",
    };
    if (title) out.title = title;
    if (description) out.description = description;
    if (image) out.image = image;
    return out;
  } catch (err) {
    logger.warn("og_fetch_error", { host: hostOf(url), code: (err as Error)?.name });
    return { outcome: "error" };
  }
}

function hostOf(url: string): string {
  try {
    return new URL(url).hostname;
  } catch {
    return "unparseable";
  }
}

/**
 * Extract a favicon URL from HTML. Tries <link rel="icon"> / <link rel="shortcut icon">
 * first, then synthesises the standard /favicon.ico path from the page origin.
 * Returns undefined if [html] or [pageUrl] is not available.
 */
function extractFavicon(html: string | null, pageUrl?: string): string | undefined {
  if (!html || !pageUrl) return undefined;
  // Match <link> tags whose rel attribute contains the token "icon" (handles any
  // token order: "icon", "shortcut icon", "icon shortcut", etc.) — case-insensitive.
  // Two patterns cover both attribute orderings (rel-first and href-first).
  const iconLink = html.match(
    /<link[^>]+rel=["'][^"']*\bicon\b[^"']*["'][^>]*href=["']([^"']+)["'][^>]*>/i,
  ) ?? html.match(
    /<link[^>]+href=["']([^"']+)["'][^>]*rel=["'][^"']*\bicon\b[^"']*["'][^>]*>/i,
  );
  if (iconLink?.[1]) {
    try {
      const faviconUrl = new URL(iconLink[1], pageUrl).href;
      // Validate the resolved favicon URL to prevent private URLs escaping to the app layer
      if (!isSafePublicUrl(faviconUrl)) return undefined;
      return faviconUrl;
    } catch {
      // malformed href — fall through to /favicon.ico
    }
  }
  // Synthesise /favicon.ico from the page origin
  try {
    const origin = new URL(pageUrl).origin;
    const faviconUrl = `${origin}/favicon.ico`;
    if (!isSafePublicUrl(faviconUrl)) return undefined;
    return faviconUrl;
  } catch {
    return undefined;
  }
}

// ---------------------------------------------------------------------------
// Internal tagged fetch result
// ---------------------------------------------------------------------------

/**
 * Internal tagged fetch result. When `html` is non-null the fetch succeeded
 * and the caller determines the final `OgOutcomeTag` from parsed metadata.
 * When `html` is null, `outcome` names the failure reason.
 * `finalUrl` is the URL of the terminal response (after any redirects followed).
 */
interface FetchResult {
  html: string | null;
  outcome: Exclude<OgOutcomeTag, "rich" | "title_only" | "image_only" | "no_meta"> | "ok";
  finalUrl?: string;
}

// Standard fetch options for a browser-like request
function browserHeaders(ua = USER_AGENT): Record<string, string> {
  return {
    "user-agent": ua,
    accept: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
    "accept-language": "en-US,en;q=0.9",
  };
}

/**
 * Drain a response body to completion so undici's HTTP/1 parser stays happy.
 * We do NOT call reader.cancel() — a mid-stream cancel leaves the HTTP/1 parser
 * paused and trips an internal assertion (assert(!this.paused) in Parser.finish).
 * This helper is used for redirect bodies, non-HTML bodies, and error bodies.
 */
async function drain(body: { getReader(): { read(): Promise<{ done: boolean; value?: Uint8Array }> } }): Promise<void> {
  try {
    const reader = body.getReader();
    for (;;) {
      const { done } = await reader.read();
      if (done) break;
    }
  } catch {
    // ignore drain errors — best-effort
  }
}

/**
 * Fetch a page's HTML with an SSRF-safe bounded redirect-follow loop.
 * Returns a tagged result — `html` is non-null only on success; `outcome` names
 * the failure reason on any non-HTML, non-2xx, redirect, or timeout.
 *
 * Security: every hop (including the initial URL) is validated by assertSafeHop
 * before the fetch. A redirect to a private/metadata host is blocked as
 * `unsafe_url`. Chains exceeding MAX_REDIRECT_HOPS return `too_many_redirects`.
 * The byte cap keeps peak memory bounded.
 *
 * MAX_REDIRECT_HOPS = max redirect *responses* followed; N redirects ⇒ N+1 fetches.
 * e.g. MAX_REDIRECT_HOPS=5 means 5 redirect responses are followed and the 6th
 * 3xx response triggers `too_many_redirects` (not an off-by-one — matches browser
 * behaviour).
 *
 * Budget: the `deadline` parameter bounds total wall-clock across ALL attempts
 * (initial + retries). Each attempt's per-fetch AbortController timeout is capped
 * at min(FETCH_TIMEOUT_MS, remaining_budget) so retries respect the overall limit.
 */
async function fetchHtmlCapped(
  url: string,
  lookup: DnsLookupAll,
  attempt = 0,   // 0 = first attempt, 1 = retry
  deadline?: number, // epoch ms — set once on attempt 0, threaded through retries
): Promise<FetchResult> {
  // Establish the overall deadline on the first attempt
  if (deadline === undefined) {
    deadline = Date.now() + TOTAL_BUDGET_MS;
  }

  // Check remaining budget before starting a new attempt
  const remainingBudget = deadline - Date.now();
  if (remainingBudget <= 0) {
    return { html: null, outcome: "timeout" };
  }

  // Per-fetch timeout capped at remaining budget
  const perFetchTimeout = Math.min(FETCH_TIMEOUT_MS, remainingBudget);

  // Use browserHeaders() as single source of truth for request headers
  const headers = attempt === 0
    ? browserHeaders(USER_AGENT)
    : { ...browserHeaders(ALT_USER_AGENT), accept: ALT_ACCEPT };

  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), perFetchTimeout);

  let currentUrl: URL;
  try {
    currentUrl = new URL(url);
  } catch {
    clearTimeout(timer);
    return { html: null, outcome: "unsafe_url" };
  }

  try {
    let hops = 0;

    for (;;) {
      // Validate EVERY hop before fetching (initial URL + each redirect target).
      // Pass deadline so DNS resolution cannot run past the total budget.
      try {
        await assertSafeHop(currentUrl, lookup, deadline);
      } catch (err) {
        const msg = err instanceof Error ? err.message : "";
        if (msg === "deadline_exceeded") return { html: null, outcome: "timeout" };
        return { html: null, outcome: "unsafe_url" };
      }

      const resp = await fetch(currentUrl.href, {
        headers,
        redirect: "manual",
        signal: controller.signal,
        // Re-checks the address at connect time (DNS rebinding).
        dispatcher: pinnedDispatcher,
      } as unknown as Parameters<typeof fetch>[1]);

      // Handle 3xx redirects manually.
      // MAX_REDIRECT_HOPS = max redirect responses followed; N redirects ⇒ N+1 fetches.
      if (resp.status >= 300 && resp.status < 400) {
        if (hops >= MAX_REDIRECT_HOPS) {
          if (resp.body) await drain(resp.body);
          return { html: null, outcome: "too_many_redirects" };
        }
        const location = resp.headers.get("location");
        if (!location) {
          if (resp.body) await drain(resp.body);
          return { html: null, outcome: "error" };
        }
        // Resolve the Location relative to the current URL (handles relative + protocol-relative)
        try {
          currentUrl = new URL(location, currentUrl.href);
        } catch {
          if (resp.body) await drain(resp.body);
          return { html: null, outcome: "error" };
        }
        hops++;
        // Drain the redirect response body to keep undici's HTTP/1 parser happy.
        // Read until done — a single read() under-drains non-empty 3xx bodies and
        // can leave undici's HTTP/1 parser stalled.
        if (resp.body) await drain(resp.body);
        continue;
      }

      // Terminal response — process it
      if (resp.status >= 400 && resp.status < 500) {
        if (resp.body) await drain(resp.body);
        // Bot-block retry: on first attempt, retry once with alternate UA.
        // Pass `currentUrl.href` (the terminal blocking URL) so the alt-UA hits
        // the actual blocking endpoint rather than restarting the whole chain.
        if (attempt === 0) {
          clearTimeout(timer);
          return fetchHtmlCapped(currentUrl.href, lookup, 1, deadline);
        }
        return { html: null, outcome: "http_4xx" };
      }
      if (!resp.ok || !resp.body) {
        if (resp.body) await drain(resp.body);
        return { html: null, outcome: "error" };
      }
      const contentType = (resp.headers.get("content-type") ?? "").toLowerCase();
      if (!contentType.includes("html")) {
        await drain(resp.body);
        return { html: null, outcome: "non_html" };
      }

      const reader = resp.body.getReader();
      const chunks: Uint8Array[] = [];
      let total = 0;
      // Read the body to a graceful end, but RETAIN only the first MAX_HTML_BYTES;
      // excess is drained and dropped so peak memory stays bounded regardless of
      // page size. We deliberately do NOT call reader.cancel() to stop early: a
      // mid-stream cancel leaves undici's HTTP/1 parser paused and trips an internal
      // assertion (assert(!this.paused) in Parser.finish), crashing the instance.
      // Draining to completion keeps the parser happy; the timeout caps slow responses.
      for (;;) {
        const { done, value } = await reader.read();
        if (done) break;
        if (value && total < MAX_HTML_BYTES) {
          const take = Math.min(value.length, MAX_HTML_BYTES - total);
          chunks.push(take === value.length ? value : value.subarray(0, take));
          total += take;
        }
      }
      const html = Buffer.concat(chunks.map((c) => Buffer.from(c))).toString("utf8");
      return { html, outcome: "ok", finalUrl: currentUrl.href };
    }
  } catch (err) {
    const isAbort = err instanceof Error && err.name === "AbortError";
    if (isAbort) {
      // Timeout retry: on first attempt, retry once (triage bucket: ~2.7% slow sites)
      if (attempt === 0) {
        clearTimeout(timer);
        return fetchHtmlCapped(url, lookup, 1, deadline);
      }
      return { html: null, outcome: "timeout" };
    }
    return { html: null, outcome: "error" };
  } finally {
    clearTimeout(timer);
  }
}
