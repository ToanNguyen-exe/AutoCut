import test from "node:test";
import assert from "node:assert/strict";
import {
  draftFromSnapshot,
  findDirtyRoleCodes,
  isDraftDirty,
  isSameRole,
  isSelfLockoutCell,
  syncPermissionDrafts,
} from "../src/lib/permissions.ts";

const role = (code, visibility, features) => ({ code, visibility, features });

test("syncPermissionDrafts giữ nháp đang sửa dở khi danh sách vai trò đổi", () => {
  // GIAO_VIEN có thay đổi chưa lưu; GIAO_VIEN2 vừa được server trả về bản mới.
  const before = [
    role("ADMIN", ["view_admin"], ["manage_users_roles"]),
    role("GIAO_VIEN", ["view_studio"], ["ai_chat"]),
    role("GIAO_VIEN2", ["view_studio"], ["ai_chat"]),
  ];
  const drafts = {
    ADMIN: draftFromSnapshot(before[0]),
    GIAO_VIEN: { visibility: ["view_studio"], features: ["ai_chat", "export_video"] },
    GIAO_VIEN2: draftFromSnapshot(before[2]),
  };

  // Server trả về GIAO_VIEN2 đã bị người khác sửa (thêm ai_analyze).
  const after = [
    before[0],
    before[1],
    role("GIAO_VIEN2", ["view_studio"], ["ai_chat", "ai_analyze"]),
  ];
  const next = syncPermissionDrafts(after, drafts, before);

  assert.deepEqual(next.GIAO_VIEN, drafts.GIAO_VIEN,
    "nháp của vai trò còn sửa dở phải được giữ nguyên");
  assert.deepEqual(next.GIAO_VIEN2.features, ["ai_chat", "ai_analyze"],
    "vai trò đang sạch phải nhận dữ liệu server mới");
});

test("syncPermissionDrafts thêm vai trò mới và bỏ vai trò đã xoá", () => {
  const roles = [role("A", ["view_studio"], [])];
  const next = syncPermissionDrafts(roles, {
    CU: draftFromSnapshot(role("CU", [], [])),
  }, []);
  assert.deepEqual(Object.keys(next), ["A"]);
  assert.deepEqual(next.A, { visibility: ["view_studio"], features: [] });
});

test("syncPermissionDrafts giữ lại nháp khi server trả về bản mới sau lần lưu hỏng giữa chừng", () => {
  // Người dùng sửa 2 vai trò; lưu vai trò đầu thành công nên `roles` đổi, vai trò
  // sau trả 403. Nháp của vai trò sau KHÔNG được biến mất.
  const savedA = role("A", ["view_studio", "view_library"], []);
  const roles = [savedA, role("B", ["view_studio"], ["ai_chat"])];
  const drafts = {
    A: draftFromSnapshot(savedA),
    B: { visibility: ["view_studio"], features: ["ai_chat", "export_video"] },
  };
  const previousRoles = [
    role("A", ["view_studio"], []),
    role("B", ["view_studio"], ["ai_chat"]),
  ];
  const next = syncPermissionDrafts(roles, drafts, previousRoles);
  assert.deepEqual(next.B.features, ["ai_chat", "export_video"],
    "phần vai trò B đang sửa phải còn sau khi A lưu xong");
  assert.deepEqual(findDirtyRoleCodes(roles, next), ["B"]);
});

test("isDraftDirty và findDirtyRoleCodes bỏ qua vai trò ADMIN", () => {
  const admin = role("ADMIN", ["view_admin"], ["manage_users_roles"]);
  const gv = role("GIAO_VIEN", ["view_studio"], ["ai_chat"]);
  const drafts = {
    ADMIN: { visibility: [], features: [] },
    GIAO_VIEN: { visibility: ["view_studio"], features: ["ai_chat", "export_video"] },
  };
  assert.equal(isDraftDirty(gv, drafts.GIAO_VIEN), true);
  assert.deepEqual(findDirtyRoleCodes([admin, gv], drafts), ["GIAO_VIEN"]);
  assert.equal(isDraftDirty(gv, undefined), false, "không có nháp thì không tính là bẩn");
});

test("isSelfLockoutCell chỉ chặn 2 quyền vào khu quản trị của chính vai trò mình", () => {
  assert.equal(isSelfLockoutCell("QUAN_LY", "quan_ly", "view_admin"), true);
  assert.equal(isSelfLockoutCell("QUAN_LY", "QUAN_LY", "manage_users_roles"), true);
  assert.equal(isSelfLockoutCell("QUAN_LY", "QUAN_LY", "export_video"), false,
    "quyền thường vẫn gỡ được khỏi chính vai trò mình");
  assert.equal(isSelfLockoutCell("GIAO_VIEN", "QUAN_LY", "view_admin"), false,
    "vai trò người khác không bị chặn");
  assert.equal(isSelfLockoutCell("QUAN_LY", null, "view_admin"), false);
});

test("isSameRole so mã vai trò không phân biệt hoa thường và khoảng trắng", () => {
  assert.equal(isSameRole(" quan_ly ", "QUAN_LY"), true);
  assert.equal(isSameRole("QUAN_LY", "GIAO_VIEN"), false);
  assert.equal(isSameRole("", undefined), true);
});
