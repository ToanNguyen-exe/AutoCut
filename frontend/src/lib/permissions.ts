import type { User } from "@/types";

export type RoleVisibilityKey =
  | "view_studio"
  | "view_review_table"
  | "view_library"
  | "view_ai_chat"
  | "view_timeline"
  | "view_transcript"
  | "view_admin";

export type RoleFeatureKey =
  | "upload_video"
  | "ai_analyze"
  | "ai_chat"
  | "edit_segments"
  | "save_project"
  | "export_video"
  | "export_json"
  | "manage_users_roles";

export interface RolePermissions {
  visibility: RoleVisibilityKey[];
  features: RoleFeatureKey[];
}

export interface PermissionCatalogItem<K extends string = string> {
  key: K;
  label: string;
  description: string;
  category: "visibility" | "feature";
}

export const VISIBILITY_CATALOG: readonly PermissionCatalogItem<RoleVisibilityKey>[] = [
  {
    key: "view_studio",
    label: "Màn hình Studio dựng video",
    description: "Hiển thị không gian dựng chính gồm trình phát video và khu vực làm việc",
    category: "visibility",
  },
  {
    key: "view_review_table",
    label: "Bảng duyệt phân đoạn (B9)",
    description: "Hiển thị tab Bảng duyệt chi tiết phân đoạn và thẻ thống kê",
    category: "visibility",
  },
  {
    key: "view_library",
    label: "Kho video dự án",
    description: "Hiển thị cột danh sách và ngăn kéo Kho video dự án",
    category: "visibility",
  },
  {
    key: "view_ai_chat",
    label: "Khung Trợ lý AI Chatbox",
    description: "Hiển thị bảng Trợ lý AI bên phải trong không gian Studio",
    category: "visibility",
  },
  {
    key: "view_timeline",
    label: "Thanh Timeline & Sóng âm",
    description: "Hiển thị track phân đoạn, sóng âm và thanh điều khiển phát video",
    category: "visibility",
  },
  {
    key: "view_transcript",
    label: "Transcript & Chi tiết phân đoạn",
    description: "Hiển thị ngăn tra cứu lời thoại Whisper và hộp thoại chi tiết đoạn",
    category: "visibility",
  },
  {
    key: "view_admin",
    label: "Trang Quản trị hệ thống (/admin)",
    description: "Hiển thị nút Quản trị trên Header và cho phép mở giao diện /admin",
    category: "visibility",
  },
];

export const FEATURE_CATALOG: readonly PermissionCatalogItem<RoleFeatureKey>[] = [
  {
    key: "upload_video",
    label: "Thêm & Upload video mới",
    description: "Cho phép mở hộp thoại Thêm Video và tải video từ máy hoặc URL lên hệ thống",
    category: "feature",
  },
  {
    key: "ai_analyze",
    label: "Phân tích AI & Bóc băng giọng nói",
    description: "Cho phép chạy Phân tích AI / Chạy lại AI (Whisper + LLM chia đoạn)",
    category: "feature",
  },
  {
    key: "ai_chat",
    label: "Trò chuyện với Trợ lý AI Chatbox",
    description: "Cho phép gửi câu hỏi và yêu cầu tới Trợ lý AI Chatbox",
    category: "feature",
  },
  {
    key: "edit_segments",
    label: "Chỉnh sửa phân đoạn & Timeline",
    description: "Cho phép cắt, gộp, đổi tên, xóa phân đoạn và chỉnh sửa trên timeline/bảng",
    category: "feature",
  },
  {
    key: "save_project",
    label: "Lưu dự án lên Server & R2",
    description: "Cho phép nhấn Lưu (Ctrl+S) để đồng bộ phân đoạn và trạng thái dự án",
    category: "feature",
  },
  {
    key: "export_video",
    label: "Cắt, Ghép & Export Video MP4/ZIP",
    description: "Cho phép render xuất video MP4, gộp các clip đã chọn và tải về máy",
    category: "feature",
  },
  {
    key: "export_json",
    label: "Xuất tệp cấu trúc JSON",
    description: "Cho phép tải xuống tệp segments.json từ thanh công cụ",
    category: "feature",
  },
  {
    key: "manage_users_roles",
    label: "Quản lý User, Role & API Key AI",
    description: "Cho phép thao tác trang quản trị người dùng, tạo/sửa Role và cấu hình Key AI",
    category: "feature",
  },
];

export const ALL_VISIBILITY_KEYS: readonly RoleVisibilityKey[] = VISIBILITY_CATALOG.map(
  (item) => item.key
);
export const ALL_FEATURE_KEYS: readonly RoleFeatureKey[] = FEATURE_CATALOG.map(
  (item) => item.key
);

export const DEFAULT_ROLE_PERMISSIONS: Record<string, RolePermissions> = {
  ADMIN: {
    visibility: [...ALL_VISIBILITY_KEYS],
    features: [...ALL_FEATURE_KEYS],
  },
  INSTRUCTOR: {
    visibility: [
      "view_studio",
      "view_review_table",
      "view_library",
      "view_ai_chat",
      "view_timeline",
      "view_transcript",
    ],
    features: [
      "upload_video",
      "ai_analyze",
      "ai_chat",
      "edit_segments",
      "save_project",
      "export_video",
      "export_json",
    ],
  },
  EDITOR: {
    visibility: [
      "view_studio",
      "view_review_table",
      "view_library",
      "view_ai_chat",
      "view_timeline",
      "view_transcript",
    ],
    features: [
      "ai_analyze",
      "ai_chat",
      "edit_segments",
      "save_project",
      "export_video",
      "export_json",
    ],
  },
  VIEWER: {
    visibility: [
      "view_studio",
      "view_review_table",
      "view_library",
      "view_timeline",
      "view_transcript",
    ],
    features: ["export_json"],
  },
};

export function normalizeRoleCode(raw: string): string {
  const folded = (raw || "")
    .replace(/đ/g, "d")
    .replace(/Đ/g, "D")
    .normalize("NFD")
    .replace(/[\u0300-\u036f]/g, "");
  return folded
    .trim()
    .toUpperCase()
    .replace(/[^A-Z0-9]+/g, "_")
    .replace(/^_+|_+$/g, "")
    .slice(0, 50)
    .replace(/_+$/g, "");
}

export function togglePermissionKey<T extends string>(
  list: readonly T[],
  key: T
): T[] {
  if (list.includes(key)) {
    return list.filter((item) => item !== key);
  }
  return [...list, key];
}

export function arePermissionSetsEqual(
  a: readonly string[],
  b: readonly string[]
): boolean {
  const setA = new Set(a);
  const setB = new Set(b);
  if (setA.size !== setB.size) {
    return false;
  }
  return Array.from(setA).every((item) => setB.has(item));
}

/* ------------------------------------------------------------------------- */
/* Nháp quyền theo vai trò — dùng cho bảng "Quản lý Tính năng"                 */
/* ------------------------------------------------------------------------- */

export interface PermissionDraft {
  visibility: RoleVisibilityKey[];
  features: RoleFeatureKey[];
}

export type PermissionDraftMap = Record<string, PermissionDraft>;

/** Phần dữ liệu vai trò mà phần so sánh nháp cần (khớp với AdminRoleItem). */
export interface RolePermissionSnapshot {
  code: string;
  visibility: readonly string[];
  features: readonly string[];
}

/** Hai quyền quyết định việc vào được khu quản trị. */
export const SELF_LOCKOUT_KEYS: readonly string[] = ["view_admin", "manage_users_roles"];

export function draftFromSnapshot(role: RolePermissionSnapshot): PermissionDraft {
  return {
    visibility: [...role.visibility] as RoleVisibilityKey[],
    features: [...role.features] as RoleFeatureKey[],
  };
}

export function isDraftDirty(role: RolePermissionSnapshot, draft?: PermissionDraft): boolean {
  if (!draft) {
    return false;
  }
  return (
    !arePermissionSetsEqual(draft.visibility, role.visibility) ||
    !arePermissionSetsEqual(draft.features, role.features)
  );
}

/**
 * Đồng bộ nháp với danh sách vai trò mới.
 *
 * <p>Chỉ vai trò đang SẠCH mới bị ghi đè bằng dữ liệu server. "Sạch" được xét
 * theo bản server TRƯỚC ĐÓ mà nháp dựa vào — nếu xét theo bản mới thì vai trò do
 * người khác sửa sẽ bị hiểu nhầm là đang sửa dở và bản mới không bao giờ hiện ra.
 */
export function syncPermissionDrafts(
  roles: readonly RolePermissionSnapshot[],
  previous: PermissionDraftMap,
  previousRoles: readonly RolePermissionSnapshot[] = []
): PermissionDraftMap {
  const baseByCode = new Map(previousRoles.map((role) => [role.code, role]));
  const next: PermissionDraftMap = {};
  for (const role of roles) {
    const draft = previous[role.code];
    const base = baseByCode.get(role.code);
    const dirty = draft ? isDraftDirty(base ?? role, draft) : false;
    next[role.code] = dirty && draft ? draft : draftFromSnapshot(role);
  }
  return next;
}

/** Mã các vai trò đang có thay đổi chưa lưu (ADMIN luôn bị khóa nên bỏ qua). */
export function findDirtyRoleCodes(
  roles: readonly RolePermissionSnapshot[],
  drafts: PermissionDraftMap
): string[] {
  return roles
    .filter((role) => role.code.toUpperCase() !== "ADMIN")
    .filter((role) => isDraftDirty(role, drafts[role.code]))
    .map((role) => role.code);
}

export function isSameRole(a: string, b?: string | null): boolean {
  return (a || "").trim().toUpperCase() === (b || "").trim().toUpperCase();
}

/**
 * Ô quyền không được phép tự gỡ: đang sửa vai trò của chính mình và quyền đó là
 * đường vào khu quản trị. Gỡ xong là mất luôn đường vào lại trang này.
 */
export function isSelfLockoutCell(
  roleCode: string,
  callerRole: string | null | undefined,
  key: string
): boolean {
  return isSameRole(roleCode, callerRole) && SELF_LOCKOUT_KEYS.includes(key);
}

function resolveUserPermissions(
  user?: Pick<User, "role" | "permissions"> | null
): RolePermissions | null {
  if (!user) {
    return null;
  }
  const roleCode = (user.role || "").trim().toUpperCase();
  if (roleCode === "ADMIN") {
    return DEFAULT_ROLE_PERMISSIONS.ADMIN;
  }
  if (
    user.permissions &&
    Array.isArray(user.permissions.visibility) &&
    Array.isArray(user.permissions.features)
  ) {
    return {
      visibility: user.permissions.visibility as RoleVisibilityKey[],
      features: user.permissions.features as RoleFeatureKey[],
    };
  }
  return DEFAULT_ROLE_PERMISSIONS[roleCode] ?? DEFAULT_ROLE_PERMISSIONS.INSTRUCTOR;
}

export function hasVisibilityPermission(
  user?: Pick<User, "role" | "permissions"> | null,
  key?: RoleVisibilityKey
): boolean {
  if (!user || !key) {
    return true;
  }
  const perms = resolveUserPermissions(user);
  if (!perms) {
    return true;
  }
  return perms.visibility.includes(key);
}

export function hasFeaturePermission(
  user?: Pick<User, "role" | "permissions"> | null,
  key?: RoleFeatureKey
): boolean {
  if (!user || !key) {
    return true;
  }
  const perms = resolveUserPermissions(user);
  if (!perms) {
    return true;
  }
  return perms.features.includes(key);
}

export function canAccessAdminPanel(
  user?: Pick<User, "role" | "permissions"> | null
): boolean {
  if (!user) {
    return false;
  }
  if ((user.role || "").trim().toUpperCase() === "ADMIN") {
    return true;
  }
  // Phải khớp đúng điều kiện backend cấp quyền vào khu quản trị.
  // Backend (JwtAuthFilter) chỉ gán ROLE_ADMIN_MANAGER khi người dùng có
  // manage_users_roles, và /api/v1/admin/** đòi ROLE_ADMIN hoặc ROLE_ADMIN_MANAGER.
  // Trước đây hàm này nhận thêm view_admin, nên role chỉ có view_admin vẫn vào
  // được trang quản trị rồi mọi lệnh gọi API đều 403 — trang trống toàn lỗi.
  // view_admin chỉ để hiện mục menu, không đủ để dùng khu quản trị.
  if (user.permissions) {
    return user.permissions.features.includes("manage_users_roles");
  }
  return false;
}
