import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");
const PAGE = path.join(FRONTEND_ROOT, "src", "app", "page.tsx");

/**
 * Highlight người dùng tự ghim trước đây chỉ nằm trong useState nên F5 là mất sạch.
 * Hai test dưới khẳng định nó được ghi vào phiên localStorage và đọc lại khi mount.
 */
test("manualHighlights duoc ghi vao phien localStorage", () => {
  const src = fs.readFileSync(PAGE, "utf8");

  const sessionBlock = src.slice(
    src.indexOf("const sessionData = {"),
    src.indexOf('localStorage.setItem("autocut_active_session"')
  );
  assert.ok(sessionBlock.length > 0, "Phải tìm thấy khối sessionData");
  assert.match(
    sessionBlock,
    /manualHighlights\s*:\s*manualHighlightOverrides/,
    "sessionData phải chứa manualHighlights: manualHighlightOverrides"
  );

  // Phải có trong mảng dependency, nếu không effect không chạy lại khi ghim/bỏ ghim.
  const depsBlock = src.slice(
    src.indexOf('localStorage.setItem("autocut_active_session"'),
    src.indexOf('localStorage.setItem("autocut_active_session"') + 900
  );
  assert.match(
    depsBlock,
    /manualHighlightOverrides\s*,?\s*\]\)/,
    "manualHighlightOverrides phải nằm trong mảng dependency của effect lưu phiên"
  );
});

test("manualHighlights duoc khoi phuc khi tai lai trang", () => {
  const src = fs.readFileSync(PAGE, "utf8");

  const restoreIdx = src.indexOf("saved.manualHighlights");
  assert.ok(
    restoreIdx > 0,
    "Phải đọc saved.manualHighlights khi khôi phục phiên, nếu không highlight vẫn mất sau F5"
  );

  const restoreBlock = src.slice(restoreIdx, restoreIdx + 400);
  assert.match(
    restoreBlock,
    /setManualHighlightOverrides\(/,
    "Phải gọi setManualHighlightOverrides với dữ liệu đã lưu"
  );
  assert.match(
    restoreBlock,
    /!Array\.isArray\(saved\.manualHighlights\)/,
    "Phải chặn trường hợp dữ liệu localStorage bị sửa thành mảng/null"
  );
});
