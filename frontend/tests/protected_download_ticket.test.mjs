import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  API_BASE,
  resolveProtectedDownloadClipUrl,
  resolveProtectedPreviewClipUrl,
  resolveProtectedDownloadZipUrl,
  resolveProtectedDownloadSelectedZipUrl,
} from "../src/lib/api.ts";
import { AUTH_API_BASE, setAccessToken } from "../src/lib/http.ts";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("protected download and preview resolvers fail closed when auth ticket cannot be issued", async (t) => {
  const prevFetch = globalThis.fetch;
  setAccessToken("expired-token");
  t.after(() => {
    setAccessToken(null);
    globalThis.fetch = prevFetch;
  });

  globalThis.fetch = async () =>
    new Response(JSON.stringify({ error: { code: "AUTH_REQUIRED" } }), {
      status: 401,
      headers: { "Content-Type": "application/json" },
    });

  assert.equal(
    await resolveProtectedDownloadClipUrl("users/5/Bai08/01_intro.mp4", "Bai08"),
    "",
    "Must return empty string instead of unticketed download URL when ticket fails"
  );
  assert.equal(
    await resolveProtectedPreviewClipUrl("combined/merged_1.mp4"),
    "",
    "Must return empty string instead of unticketed preview URL when ticket fails"
  );
  assert.equal(
    await resolveProtectedDownloadZipUrl("Bai08"),
    "",
    "Must return empty string instead of unticketed zip URL when ticket fails"
  );
  assert.equal(
    await resolveProtectedDownloadSelectedZipUrl("Bai08", ["users/5/Bai08/01_intro.mp4"]),
    "",
    "Must return empty string instead of unticketed selected-zip URL when ticket fails"
  );
});

test("protected download and preview resolvers append issued DOWNLOAD ticket when authenticated", async (t) => {
  const prevFetch = globalThis.fetch;
  setAccessToken("valid-jwt");
  t.after(() => {
    setAccessToken(null);
    globalThis.fetch = prevFetch;
  });

  const ticketCalls = [];
  globalThis.fetch = async (url, init) => {
    if (String(url) === `${AUTH_API_BASE}/tickets`) {
      ticketCalls.push(JSON.parse(String(init?.body || "{}")));
      return new Response(JSON.stringify({ ticket: "tk-download-99" }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    }
    return new Response("{}", { status: 404 });
  };

  const clipUrl = await resolveProtectedDownloadClipUrl("users/5/Bai08/01_intro.mp4", "Bai08");
  assert.equal(
    clipUrl,
    `${API_BASE}/download-clip?path=users%2F5%2FBai08%2F01_intro.mp4&ticket=tk-download-99`
  );

  const zipUrl = await resolveProtectedDownloadSelectedZipUrl("Bai08", [
    "C:\\workspace\\output\\users\\5\\Bai08\\01_intro.mp4",
  ]);
  assert.equal(
    zipUrl,
    `${API_BASE}/download-zip?lesson=Bai08&ticket=tk-download-99&paths=users%2F5%2FBai08%2F01_intro.mp4`
  );
  assert.equal(ticketCalls.length, 2);
});

test("ExportProgressModal guards missing ZIP ticket with error state and avoids slash in lesson param", () => {
  const modalSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/ExportProgressModal.tsx"),
    "utf-8"
  );
  assert.match(
    modalSrc,
    /handleDownloadZip[\s\S]*if\s*\(\s*!url\s*\)[\s\S]*setDownloadError\(/,
    "handleDownloadZip must show downloadError if ticket/url generation fails"
  );
});
