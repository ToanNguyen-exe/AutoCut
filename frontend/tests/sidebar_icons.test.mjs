import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("StudioSidebar removes AudioWaveform, Bot (AI), Settings, and Lock icons while keeping core navigation", () => {
  const sidebarSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/StudioSidebar.tsx"),
    "utf-8"
  );

  assert.doesNotMatch(sidebarSrc, /\bAudioWaveform\b/, "Must remove AudioWaveform icon");
  assert.equal(sidebarSrc.includes("Khoảng lặng âm thanh"), false, "Must remove audio silence button");
  assert.doesNotMatch(sidebarSrc, /\bBot\b/, "Must remove duplicate Bot AI icon from left sidebar");
  assert.equal(sidebarSrc.includes("Trợ lý LLM Phân đoạn"), false, "Must remove duplicate AI button");
  assert.doesNotMatch(sidebarSrc, /\bSettings\b/, "Must remove Settings icon");
  assert.equal(sidebarSrc.includes("Cấu hình hệ thống"), false, "Must remove system settings button");
  assert.doesNotMatch(sidebarSrc, /\bLock\b/, "Must remove Lock icon");
  assert.equal(sidebarSrc.includes("Khóa dự án"), false, "Must remove project lock button");

  // Core navigation and collapse toggle must remain intact
  assert.ok(sidebarSrc.includes("Home"), "Must keep Studio Home icon");
  assert.ok(sidebarSrc.includes("TableProperties"), "Must keep Review Table icon");
  assert.ok(sidebarSrc.includes("FileText"), "Must keep Transcript icon");
  assert.ok(sidebarSrc.includes("Film"), "Must keep Video Library icon");
  assert.ok(sidebarSrc.includes("PanelLeftClose"), "Must keep sidebar collapse button");
  assert.ok(sidebarSrc.includes("Crown"), "Must keep Pro badge");
});
