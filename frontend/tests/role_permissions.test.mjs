import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  VISIBILITY_CATALOG,
  FEATURE_CATALOG,
  hasVisibilityPermission,
  hasFeaturePermission,
  normalizeRoleCode,
  togglePermissionKey,
  arePermissionSetsEqual,
} from "../src/lib/permissions.ts";
import {
  isAdminUser,
  fetchAdminRoles,
  createAdminRole,
  updateAdminRole,
  deleteAdminRole,
} from "../src/lib/admin.ts";
import { AUTH_API_BASE, setAccessToken } from "../src/lib/http.ts";

const FRONTEND_ROOT = path.resolve(import.meta.dirname, "..");
const ADMIN_ORIGIN = AUTH_API_BASE.replace(/\/api\/v1\/auth$/, "");

test("permissions.ts chuẩn hóa mã role tiếng Việt, kiểm tra quyền hiển thị và tính năng chính xác", () => {
  assert.equal(normalizeRoleCode("Trợ giảng AI & Kiểm duyệt"), "TRO_GIANG_AI_KIEM_DUYET");
  assert.equal(normalizeRoleCode("  đặc biệt 01 "), "DAC_BIET_01");

  assert.ok(VISIBILITY_CATALOG.length >= 7);
  assert.ok(FEATURE_CATALOG.length >= 8);

  // Guest (null) vẫn giữ tương thích chế độ mở mặc định
  assert.equal(hasVisibilityPermission(null, "view_studio"), true);
  assert.equal(hasFeaturePermission(null, "ai_chat"), true);

  // ADMIN luôn có toàn quyền
  const adminUser = { role: "ADMIN" };
  assert.equal(hasVisibilityPermission(adminUser, "view_admin"), true);
  assert.equal(hasFeaturePermission(adminUser, "manage_users_roles"), true);

  // Role tùy chỉnh chỉ bật một số quyền tích chọn
  const qaUser = {
    role: "KIEM_DUYET",
    permissions: {
      visibility: ["view_studio", "view_review_table"],
      features: ["export_json"],
    },
  };
  assert.equal(hasVisibilityPermission(qaUser, "view_studio"), true);
  assert.equal(hasVisibilityPermission(qaUser, "view_review_table"), true);
  assert.equal(hasVisibilityPermission(qaUser, "view_ai_chat"), false);
  assert.equal(hasVisibilityPermission(qaUser, "view_timeline"), false);
  assert.equal(hasVisibilityPermission(qaUser, "view_admin"), false);

  assert.equal(hasFeaturePermission(qaUser, "export_json"), true);
  assert.equal(hasFeaturePermission(qaUser, "ai_chat"), false);
  assert.equal(hasFeaturePermission(qaUser, "upload_video"), false);
  assert.equal(hasFeaturePermission(qaUser, "export_video"), false);
  assert.equal(isAdminUser(qaUser), false);

  // Role tùy chỉnh được tích quyền Admin thì isAdminUser trả true
  const customSubAdmin = {
    role: "QUAN_LY_KHOA",
    permissions: {
      visibility: ["view_studio", "view_admin"],
      features: ["manage_users_roles"],
    },
  };
  assert.equal(isAdminUser(customSubAdmin), true);

  // Toggle helper & set equality
  assert.deepEqual(togglePermissionKey(["view_studio"], "view_timeline"), [
    "view_studio",
    "view_timeline",
  ]);
  assert.deepEqual(togglePermissionKey(["view_studio", "view_timeline"], "view_studio"), [
    "view_timeline",
  ]);
  assert.equal(arePermissionSetsEqual(["a", "b"], ["b", "a"]), true);
  assert.equal(arePermissionSetsEqual(["a", "b"], ["a", "c"]), false);
  assert.equal(arePermissionSetsEqual(["a"], ["a", "b"]), false);
});

test("Admin Role API client gọi đúng GET/POST/PUT/DELETE /api/v1/admin/roles với Bearer JWT", async (t) => {
  const prevFetch = globalThis.fetch;
  setAccessToken("jwt-role-admin");
  t.after(() => {
    setAccessToken(null);
    globalThis.fetch = prevFetch;
  });

  const calls = [];
  globalThis.fetch = async (url, init) => {
    calls.push({
      url: String(url),
      method: init?.method || "GET",
      auth: new Headers(init?.headers).get("Authorization"),
      body: init?.body ? JSON.parse(String(init.body)) : null,
    });

    if (String(url).endsWith("/api/v1/admin/roles") && (!init?.method || init.method === "GET")) {
      return new Response(
        JSON.stringify({
          roles: [
            {
              code: "ADMIN",
              name: "Quản trị viên (ADMIN)",
              description: "",
              systemDefault: true,
              visibility: ["view_studio", "view_admin"],
              features: ["manage_users_roles"],
              userCount: 1,
            },
          ],
          catalog: { visibility: [], features: [] },
        }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }

    if (String(url).endsWith("/api/v1/admin/roles") && init?.method === "POST") {
      return new Response(
        JSON.stringify({
          status: "SUCCESS",
          role: {
            code: "TRO_GIANG",
            name: "Trợ giảng",
            description: "Duyệt bài",
            systemDefault: false,
            visibility: ["view_studio", "view_review_table"],
            features: ["ai_chat"],
            userCount: 0,
          },
        }),
        { status: 201, headers: { "Content-Type": "application/json" } }
      );
    }

    if (String(url).endsWith("/api/v1/admin/roles/TRO_GIANG") && init?.method === "PUT") {
      return new Response(
        JSON.stringify({
          status: "SUCCESS",
          role: {
            code: "TRO_GIANG",
            name: "Trợ giảng Pro",
            description: "Duyệt & Xuất",
            systemDefault: false,
            visibility: ["view_studio", "view_review_table", "view_timeline"],
            features: ["ai_chat", "export_json"],
            userCount: 0,
          },
        }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }

    if (String(url).endsWith("/api/v1/admin/roles/TRO_GIANG") && init?.method === "DELETE") {
      return new Response(JSON.stringify({ status: "SUCCESS", code: "TRO_GIANG" }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    }

    return new Response("{}", { status: 404 });
  };

  const listRes = await fetchAdminRoles();
  assert.equal(listRes.ok, true);
  assert.equal(listRes.roles.length, 1);

  const createRes = await createAdminRole({
    name: "Trợ giảng",
    description: "Duyệt bài",
    visibility: ["view_studio", "view_review_table"],
    features: ["ai_chat"],
  });
  assert.equal(createRes.ok, true);
  assert.equal(createRes.role?.code, "TRO_GIANG");

  const updateRes = await updateAdminRole("TRO_GIANG", {
    name: "Trợ giảng Pro",
    description: "Duyệt & Xuất",
    visibility: ["view_studio", "view_review_table", "view_timeline"],
    features: ["ai_chat", "export_json"],
  });
  assert.equal(updateRes.ok, true);
  assert.equal(updateRes.role?.name, "Trợ giảng Pro");

  const delRes = await deleteAdminRole("TRO_GIANG");
  assert.equal(delRes.ok, true);

  assert.equal(calls[0].url, `${ADMIN_ORIGIN}/api/v1/admin/roles`);
  assert.equal(calls[0].auth, "Bearer jwt-role-admin");
  assert.equal(calls[1].method, "POST");
  assert.equal(calls[2].method, "PUT");
  assert.equal(calls[3].method, "DELETE");
});

test("Giao diện /admin tích hợp màn tạo Role & tích chọn quyền hiển thị + tính năng và Studio áp dụng quyền", () => {
  const adminPageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/app/admin/page.tsx"),
    "utf-8"
  );
  assert.ok(adminPageSrc.includes("createAdminRole"), "/admin phải hỗ trợ tạo Role mới");
  assert.ok(adminPageSrc.includes("updateAdminRole"), "/admin phải hỗ trợ cập nhật checkbox quyền Role");
  assert.ok(adminPageSrc.includes("deleteAdminRole"), "/admin phải hỗ trợ xóa Role tùy chỉnh");
  assert.ok(adminPageSrc.includes("VISIBILITY_CATALOG"), "/admin phải render nhóm quyền hiển thị màn hình");
  assert.ok(adminPageSrc.includes("FEATURE_CATALOG"), "/admin phải render nhóm quyền sử dụng tính năng");

  const studioPageSrc = fs.readFileSync(
    path.join(FRONTEND_ROOT, "src/app/page.tsx"),
    "utf-8"
  );
  assert.ok(studioPageSrc.includes("hasVisibilityPermission"), "Studio page.tsx phải kiểm quyền hiển thị từng khối");
  assert.ok(studioPageSrc.includes("hasFeaturePermission"), "Studio page.tsx phải kiểm quyền sử dụng từng tính năng");
});


test("canAccessAdminPanel chỉ cho vào khi backend cũng cho gọi API quản trị", async () => {
  const mod = await import("../src/lib/permissions.ts");
  const { canAccessAdminPanel } = mod;

  // ADMIN thật: luôn vào được.
  assert.equal(canAccessAdminPanel({ role: "ADMIN" }), true);

  // Có manage_users_roles -> backend cấp ROLE_ADMIN_MANAGER -> vào được.
  assert.equal(
    canAccessAdminPanel({
      role: "QUAN_LY",
      permissions: { visibility: ["view_studio"], features: ["manage_users_roles"] },
    }),
    true
  );

  // Chỉ có view_admin mà KHÔNG có manage_users_roles: backend trả 403 cho mọi
  // /api/v1/admin/**, nên frontend cũng phải chặn — trước đây vẫn cho vào và
  // người dùng thấy trang quản trị trống toàn lỗi.
  assert.equal(
    canAccessAdminPanel({
      role: "KIEM_DUYET",
      permissions: { visibility: ["view_studio", "view_admin"], features: ["export_json"] },
    }),
    false,
    "view_admin một mình không đủ: backend không cấp ROLE_ADMIN_MANAGER"
  );

  assert.equal(canAccessAdminPanel(null), false);
});
