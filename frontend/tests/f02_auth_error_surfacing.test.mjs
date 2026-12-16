import test from "node:test";
import assert from "node:assert/strict";
import { saveProjectToBackend, fetchVideoPeaks } from "../src/lib/api.ts";
import { setAccessToken } from "../src/lib/http.ts";

/**
 * F02 đã chuyển /save và /peaks sang bắt buộc đăng nhập. Test này chốt hành vi:
 * 401/403 phải được trả về như một LỖI có thông điệp, không được rơi vào nhánh
 * "fallback" để UI báo "đã lưu cục bộ" (thành công giả).
 */

function stubFetch(status, body) {
  const orig = globalThis.fetch;
  globalThis.fetch = async () =>
    new Response(JSON.stringify(body), {
      status,
      headers: { "Content-Type": "application/json" },
    });
  return () => {
    globalThis.fetch = orig;
  };
}

test("saveProjectToBackend: 401 trả lỗi đọc được từ backend, KHÔNG phải fallback", async () => {
  setAccessToken(null);
  const restore = stubFetch(401, {
    error: { code: "AUTH_REQUIRED", message: "Cần đăng nhập để thao tác trên dự án.", details: {} },
  });
  try {
    const res = await saveProjectToBackend({ segments: [] });
    assert.equal(res.source, "api", "401 phải giữ source=api, không được là fallback");
    assert.equal(res.status, 401);
    assert.ok(res.error && res.error.includes("đăng nhập"), `thông điệp lỗi phải nói cần đăng nhập, nhận: ${res.error}`);
    assert.equal(res.data, undefined, "không được coi là lưu thành công");
  } finally {
    restore();
  }
});

test("saveProjectToBackend: 403 trả lỗi quyền, KHÔNG phải fallback", async () => {
  setAccessToken(null);
  const restore = stubFetch(403, {
    error: { code: "ACCESS_DENIED", message: "Bạn không có quyền lưu dự án này.", details: {} },
  });
  try {
    const res = await saveProjectToBackend({ segments: [] });
    assert.equal(res.source, "api");
    assert.equal(res.status, 403);
    assert.ok(res.error && res.error.includes("quyền"), `nhận: ${res.error}`);
  } finally {
    restore();
  }
});

test("fetchVideoPeaks: 401 trả lỗi, không im lặng trả mảng rỗng", async () => {
  setAccessToken(null);
  const restore = stubFetch(401, {
    error: { code: "AUTH_REQUIRED", message: "Cần đăng nhập để thao tác trên dự án.", details: {} },
  });
  try {
    const res = await fetchVideoPeaks("Bài giảng", "7");
    assert.ok(res.error, "phải có error, không được trả rỗng lặng lẽ");
    assert.equal(res.data, undefined);
    assert.equal(res.source, "api", "401 phải giữ source=api, không được rơi về fallback");
    assert.equal(res.status, 401);
  } finally {
    restore();
  }
});
