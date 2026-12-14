import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");

test("AdminHeader component integrates navigation tabs, Studio return, appearance pickers, and account menu", () => {
  const headerPath = path.join(FRONTEND_ROOT, "src/components/AdminHeader.tsx");
  assert.ok(fs.existsSync(headerPath), "AdminHeader.tsx must exist");
  const src = fs.readFileSync(headerPath, "utf-8");

  assert.match(src, /<header[\s>]/, "AdminHeader must render semantic <header>");
  assert.ok(src.includes("FontSizePicker"), "AdminHeader must reuse FontSizePicker");
  assert.ok(src.includes("ThemeColorPicker"), "AdminHeader must reuse ThemeColorPicker");
  assert.ok(src.includes("AccountModal"), "AdminHeader must reuse AccountModal for profile/password");
  assert.ok(src.includes("logoutUser"), "AdminHeader must support logout");
  assert.ok(src.includes("users") && src.includes("roles") && src.includes("ai-keys"),
    "AdminHeader must provide navigation across users, roles, and ai-keys sections");
});

test("AdminFooter component renders semantic footer with quick links and storage status", () => {
  const footerPath = path.join(FRONTEND_ROOT, "src/components/AdminFooter.tsx");
  assert.ok(fs.existsSync(footerPath), "AdminFooter.tsx must exist");
  const src = fs.readFileSync(footerPath, "utf-8");

  assert.match(src, /<footer[\s>]/, "AdminFooter must render semantic <footer>");
  assert.ok(src.includes("AutoCut"), "AdminFooter must display AutoCut branding");
  assert.ok(src.includes("ADMIN_SECTION_ITEMS"),
    "AdminFooter must reuse ADMIN_SECTION_ITEMS to link to users, roles, and ai-keys sections");
  assert.ok(src.includes("canPersistToDb"), "AdminFooter must surface API key storage mode");
});

test("AdminDashboardPage wraps Users, Roles, and AI Keys tabs with shared AdminHeader and AdminFooter", () => {
  const adminPageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/app/admin/page.tsx"),
    "utf-8"
  );

  assert.ok(adminPageSrc.includes("<AdminHeader"), "/admin/page.tsx must render AdminHeader");
  assert.ok(adminPageSrc.includes("<AdminFooter"), "/admin/page.tsx must render AdminFooter");
  assert.ok(adminPageSrc.includes("applyWebBackgroundColor"),
    "/admin/page.tsx must apply saved Studio theme background color");

  // Ensure role creation and permission matrix remain wired
  assert.ok(adminPageSrc.includes("createAdminRole"), "Admin page must keep custom role creation");
  assert.ok(adminPageSrc.includes("VISIBILITY_CATALOG"), "Admin page must keep visibility checkboxes");
  assert.ok(adminPageSrc.includes("FEATURE_CATALOG"), "Admin page must keep feature checkboxes");
});
