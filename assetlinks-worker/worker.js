// Serves the Digital Asset Links file that proves the Zen Android
// app (com.zen) belongs to this domain. The wallet checks this file
// against the app's signing certificate before silently
// re-authorizing a send; without it, sends are declined.
//
// Deploy: wrangler deploy   (from this directory)
// Live at: https://zen.suvo-uio.workers.dev/.well-known/assetlinks.json

// SHA-256 fingerprint of the debug signing certificate used for the
// development builds. When a release keystore exists, add its
// fingerprint to this list as well.
const CERT_FINGERPRINTS = [
  "47:8A:BC:A0:EA:0A:67:A0:BE:3F:D7:07:64:B9:8C:E1:16:AC:57:2E:34:F7:22:60:10:32:2A:B5:B7:61:8E:9F",
];

const ASSETLINKS = [
  {
    relation: ["delegate_permission/common.handle_all_urls"],
    target: {
      namespace: "android_app",
      package_name: "com.zen",
      sha256_cert_fingerprints: CERT_FINGERPRINTS,
    },
  },
];

export default {
  async fetch(request) {
    const url = new URL(request.url);

    if (url.pathname === "/.well-known/assetlinks.json") {
      return Response.json(ASSETLINKS, {
        headers: {
          "access-control-allow-origin": "*",
          "content-type": "application/json",
        },
      });
    }

    if (url.pathname === "/") {
      return new Response("Zen\n", {
        headers: { "content-type": "text/plain; charset=utf-8" },
      });
    }

    return new Response("Not found\n", { status: 404 });
  },
};
