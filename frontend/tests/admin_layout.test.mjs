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
  assert.ok(adminPageSrc.includes("<AdminSidebar"), "/admin/page.tsx must render AdminSidebar");
  assert.ok(adminPageSrc.includes("<AdminFeatureMatrix"), "/admin/page.tsx must render AdminFeatureMatrix");
  assert.ok(adminPageSrc.includes("<AdminFooter"), "/admin/page.tsx must render AdminFooter");
  assert.ok(adminPageSrc.includes("applyWebBackgroundColor"),
    "/admin/page.tsx must apply saved Studio theme background color");

  // Ensure role creation and permission matrix remain wired
  assert.ok(adminPageSrc.includes("createAdminRole"), "Admin page must keep custom role creation");
  assert.ok(adminPageSrc.includes("VISIBILITY_CATALOG"), "Admin page must keep visibility checkboxes");
  assert.ok(adminPageSrc.includes("FEATURE_CATALOG"), "Admin page must keep feature checkboxes");
});

test("AdminHeader fixes wrapping/broken header and connects to left AdminSidebar", () => {
  const headerSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/AdminHeader.tsx"),
    "utf-8"
  );
  assert.ok(!headerSrc.includes("shadow-2xs"), "AdminHeader must use valid Tailwind v3 shadows, not shadow-2xs");
  assert.match(headerSrc, /sm:flex-nowrap|flex-nowrap/, "AdminHeader must prevent wrapping into jagged header rows on desktop");
  assert.ok(headerSrc.includes("onToggleSidebar"), "AdminHeader must expose mobile sidebar toggle");
  assert.ok(headerSrc.includes("features"), "ADMIN_SECTION_ITEMS must include dedicated features section");
});

test("AdminSidebar provides fixed vertical navigation for users, roles, features, and AI keys", () => {
  const sidebarPath = path.join(FRONTEND_ROOT, "src/components/AdminSidebar.tsx");
  assert.ok(fs.existsSync(sidebarPath), "AdminSidebar.tsx must exist");
  const src = fs.readFileSync(sidebarPath, "utf-8");

  assert.match(src, /<aside[\s>]/, "AdminSidebar must render semantic <aside>");
  assert.ok(src.includes("ADMIN_SECTION_ITEMS"), "AdminSidebar must share ADMIN_SECTION_ITEMS");
  assert.ok(src.includes("onCreateRole"), "AdminSidebar must expose direct Create Role action");
  assert.ok(src.includes("roles"), "AdminSidebar must display roles summary to avoid empty space");
});

test("AdminFeatureMatrix renders Role x Visibility & Feature matrix with save/reset and ADMIN lock", () => {
  const matrixPath = path.join(FRONTEND_ROOT, "src/components/AdminFeatureMatrix.tsx");
  assert.ok(fs.existsSync(matrixPath), "AdminFeatureMatrix.tsx must exist");
  const src = fs.readFileSync(matrixPath, "utf-8");

  assert.ok(src.includes("VISIBILITY_CATALOG"), "Matrix must include UI visibility permissions");
  assert.ok(src.includes("FEATURE_CATALOG"), "Matrix must include functional feature permissions");
  assert.ok(src.includes("onSaveRoles"), "Matrix must support saving modified role permissions");
  assert.ok(src.includes("ADMIN"), "Matrix must lock ADMIN role permissions");
  assert.ok(src.includes("wasGrantedInRole"), "Matrix must allow removing existing permissions even if caller lacks them");
});

test("AdminDashboardPage removes redundant nested tabs and fills user view with role summary", () => {
  const adminPageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/app/admin/page.tsx"),
    "utf-8"
  );

  assert.ok(!adminPageSrc.includes("max-w-6xl"), "Admin page main container should use full horizontal workspace beside sidebar instead of narrow max-w-6xl");
  assert.ok(!adminPageSrc.includes("shadow-2xs"), "Admin page must not use invalid Tailwind v4 shadow-2xs");
  assert.ok(adminPageSrc.includes("activeSection === \"users\""), "Admin page must render unified section switching from sidebar");
  assert.ok(adminPageSrc.includes("activeSection === \"features\""), "Admin page must render dedicated features matrix section");
});

test("Admin features section uses plain 'Quản lý Tính năng' heading and 'Lưu' button without 'ma trận'", () => {
  const adminPageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/app/admin/page.tsx"),
    "utf-8"
  );
  const headerSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/AdminHeader.tsx"),
    "utf-8"
  );
  const sidebarSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/AdminSidebar.tsx"),
    "utf-8"
  );
  const matrixSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/components/AdminFeatureMatrix.tsx"),
    "utf-8"
  );

  for (const [label, content] of [
    ["admin/page.tsx", adminPageSrc],
    ["AdminHeader.tsx", headerSrc],
    ["AdminSidebar.tsx", sidebarSrc],
    ["AdminFeatureMatrix.tsx", matrixSrc],
  ]) {
    assert.ok(
      !/ma trận/i.test(content),
      `${label} must not expose technical 'ma trận' wording to end users`
    );
  }
  assert.ok(matrixSrc.includes("Quản lý Tính năng"), "Feature section heading must be 'Quản lý Tính năng'");
  assert.ok(!matrixSrc.includes("Lưu ma trận"), "Save button must say 'Lưu', not 'Lưu ma trận'");
  assert.match(matrixSrc, />[\s\r\n]*Lưu\{/, "Save button must display 'Lưu'");
});

test("Next config isolates dev and build output dirs to prevent /admin -> / chunk errors", () => {
  const nextConfigSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "next.config.mjs"),
    "utf-8"
  );
  assert.ok(
    nextConfigSrc.includes("distDir") && nextConfigSrc.includes(".next-dev"),
    "next.config.mjs must isolate distDir between next dev (.next-dev) and next build (.next)"
  );
  assert.ok(
    !nextConfigSrc.includes("cleanDistDir: false"),
    "next.config.mjs must not keep cleanDistDir: false which preserves stale build artifacts"
  );
});
