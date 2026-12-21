"use client";

import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { User } from "@/types";
import { ensureAuthenticated, getCurrentUser } from "@/lib/auth";
import {
  ADMIN_ROLE_OPTIONS,
  AdminRoleItem,
  AdminUserItem,
  AiProviderKeyStatus,
  SystemRole,
  createAdminRole,
  deleteAdminAiKey,
  deleteAdminRole,
  fetchAdminAiKeys,
  fetchAdminRoles,
  fetchAdminUsers,
  filterAdminUsers,
  formatBytesCompact,
  isAdminUser,
  saveAdminAiKey,
  testAdminAiKey,
  updateAdminRole,
  updateAdminUserRole,
} from "@/lib/admin";
import {
  ALL_FEATURE_KEYS,
  ALL_VISIBILITY_KEYS,
  FEATURE_CATALOG,
  RoleFeatureKey,
  RoleVisibilityKey,
  SELF_LOCKOUT_KEYS,
  VISIBILITY_CATALOG,
  hasFeaturePermission,
  hasVisibilityPermission,
  isSelfLockoutCell,
  normalizeRoleCode,
  togglePermissionKey,
} from "@/lib/permissions";
import { AdminFooter } from "@/components/AdminFooter";
import { AdminHeader, AdminSection } from "@/components/AdminHeader";
import { AdminSidebar } from "@/components/AdminSidebar";
import {
  AdminFeatureMatrix,
  RoleMatrixUpdateItem,
} from "@/components/AdminFeatureMatrix";
import {
  DEFAULT_BG_COLOR,
  THEME_STORAGE_KEY,
  applyWebBackgroundColor,
} from "@/components/ThemeColorPicker";
import {
  AlertCircle,
  ArrowLeft,
  ArrowRight,
  CheckCircle2,
  Eye,
  EyeOff,
  FlaskConical,
  HardDrive,
  LayoutGrid,
  Loader2,
  Lock,
  Plus,
  Save,
  Search,
  Shield,
  ShieldCheck,
  SlidersHorizontal,
  Trash2,
  Users,
} from "lucide-react";

const PROVIDER_SCOPE_NOTE: Record<string, string> = {
  groq: "Dùng cho Bóc băng giọng nói (Whisper STT) & Trợ lý AI Chatbox",
  gemini: "Dùng cho Phân đoạn thông minh video & Trợ lý AI Chatbox",
  openai: "Dùng cho Trợ lý AI Chatbox (GPT-4o mini)",
  anthropic: "Dùng cho Trợ lý AI Chatbox (Claude AI)",
};

export default function AdminDashboardPage() {
  const router = useRouter();
  const [authChecked, setAuthChecked] = useState(false);
  const [currentUser, setCurrentUser] = useState<User | null>(null);
  const [activeSection, setActiveSection] = useState<AdminSection>("users");
  const [mobileSidebarOpen, setMobileSidebarOpen] = useState(false);

  // Users & Roles state
  const [users, setUsers] = useState<AdminUserItem[]>([]);
  const [roles, setRoles] = useState<AdminRoleItem[]>([]);
  const [loadingUsers, setLoadingUsers] = useState(false);
  const [userSearch, setUserSearch] = useState("");
  const [roleFilter, setRoleFilter] = useState("ALL");
  const [updatingUserId, setUpdatingUserId] = useState<string | null>(null);

  // Role builder / permission editor state
  const [roleEditorMode, setRoleEditorMode] = useState<"create" | "edit">("edit");
  const [selectedRoleCode, setSelectedRoleCode] = useState<string>("INSTRUCTOR");
  const [roleNameDraft, setRoleNameDraft] = useState("");
  const [roleCodeDraft, setRoleCodeDraft] = useState("");
  const [roleCodeDirty, setRoleCodeDirty] = useState(false);
  const [roleDescDraft, setRoleDescDraft] = useState("");
  const [roleVisibilityDraft, setRoleVisibilityDraft] = useState<RoleVisibilityKey[]>([
    "view_studio",
    "view_timeline",
    "view_transcript",
  ]);
  const [roleFeaturesDraft, setRoleFeaturesDraft] = useState<RoleFeatureKey[]>([]);
  const [savingRole, setSavingRole] = useState(false);

  // AI Keys state
  const [providers, setProviders] = useState<AiProviderKeyStatus[]>([]);
  const [canPersistToDb, setCanPersistToDb] = useState(true);
  const [loadingKeys, setLoadingKeys] = useState(false);
  const [keyDrafts, setKeyDrafts] = useState<Record<string, string>>({});
  const [modelDrafts, setModelDrafts] = useState<Record<string, string>>({});
  const [revealedDrafts, setRevealedDrafts] = useState<Record<string, boolean>>({});
  const [busyProvider, setBusyProvider] = useState<string | null>(null);
  const [providerTestFeedback, setProviderTestFeedback] = useState<
    Record<string, { ok: boolean; message: string }>
  >({});

  // Global notice & theme state
  const [notice, setNotice] = useState<{ type: "success" | "error"; message: string } | null>(null);
  const [themeBgColor, setThemeBgColor] = useState<string>(DEFAULT_BG_COLOR);

  const roleSelectionRef = useRef<{ mode: "create" | "edit"; code: string }>({
    mode: "edit",
    code: "INSTRUCTOR",
  });
  roleSelectionRef.current = { mode: roleEditorMode, code: selectedRoleCode };

  const applyRoleToDraft = useCallback((role: AdminRoleItem) => {
    setRoleEditorMode("edit");
    setSelectedRoleCode(role.code);
    setRoleNameDraft(role.name);
    setRoleCodeDraft(role.code);
    setRoleCodeDirty(true);
    setRoleDescDraft(role.description || "");
    setRoleVisibilityDraft([...role.visibility]);
    setRoleFeaturesDraft([...role.features]);
  }, []);

  const openCreateRoleForm = useCallback(() => {
    setActiveSection("roles");
    setRoleEditorMode("create");
    setSelectedRoleCode("");
    setRoleNameDraft("");
    setRoleCodeDraft("");
    setRoleCodeDirty(false);
    setRoleDescDraft("");
    setRoleVisibilityDraft(["view_studio", "view_timeline", "view_transcript"]);
    setRoleFeaturesDraft(["export_json"]);
  }, []);

  const loadAllAdminData = useCallback(async () => {
    setLoadingUsers(true);
    setLoadingKeys(true);
    const [usersRes, rolesRes, keysRes] = await Promise.all([
      fetchAdminUsers(),
      fetchAdminRoles(),
      fetchAdminAiKeys(),
    ]);
    if (usersRes.ok) {
      setUsers(usersRes.users);
    } else if (usersRes.error) {
      setNotice({ type: "error", message: usersRes.error });
    }
    if (rolesRes.ok) {
      setRoles(rolesRes.roles);
      const { mode, code } = roleSelectionRef.current;
      if (mode === "edit" && rolesRes.roles.length > 0) {
        const currentTarget =
          rolesRes.roles.find((r) => r.code === code) || rolesRes.roles[0];
        applyRoleToDraft(currentTarget);
      }
    } else if (rolesRes.error) {
      setNotice({ type: "error", message: rolesRes.error });
    }
    if (keysRes.ok) {
      setCanPersistToDb(keysRes.canPersistToDb);
      setProviders(keysRes.providers);
      setModelDrafts((prev) => {
        const next = { ...prev };
        for (const p of keysRes.providers) {
          if (!(p.provider in next)) {
            next[p.provider] = p.defaultModel || "";
          }
        }
        return next;
      });
    } else if (keysRes.error) {
      setNotice({ type: "error", message: keysRes.error });
    }
    setLoadingUsers(false);
    setLoadingKeys(false);
  }, [applyRoleToDraft]);

  useEffect(() => {
    let active = true;
    const cached = getCurrentUser();
    if (cached) {
      setCurrentUser(cached);
    }

    ensureAuthenticated().then(async (verified) => {
      if (!active) return;
      if (!verified) {
        router.push("/login");
        return;
      }
      setCurrentUser(verified);
      setAuthChecked(true);
      if (isAdminUser(verified)) {
        await loadAllAdminData();
      }
    });

    return () => {
      active = false;
    };
  }, [router, loadAllAdminData]);

  useEffect(() => {
    if (typeof window === "undefined") return;
    try {
      const saved = window.localStorage.getItem(THEME_STORAGE_KEY);
      if (saved) {
        setThemeBgColor(saved);
        applyWebBackgroundColor(saved);
      }
    } catch {
      // Bỏ qua lỗi đọc storage
    }
  }, []);

  const filteredUsers = useMemo(
    () => filterAdminUsers(users, userSearch, roleFilter),
    [users, userSearch, roleFilter]
  );

  const configuredProvidersCount = useMemo(
    () => providers.filter((p) => p.configured).length,
    [providers]
  );

  const userSummary = useMemo(() => {
    const activeCount = users.filter((u) => u.is_active !== false).length;
    const adminCount = users.filter((u) => (u.role || "").toUpperCase() === "ADMIN").length;
    const totalStorageUsed = users.reduce((sum, u) => sum + (u.storage_used_bytes || 0), 0);
    const customRolesCount = roles.filter((r) => !r.systemDefault).length;
    return { activeCount, adminCount, totalStorageUsed, customRolesCount };
  }, [users, roles]);

  const totalCatalogCount = VISIBILITY_CATALOG.length + FEATURE_CATALOG.length;

  const handleThemeColorChange = useCallback((color: string) => {
    setThemeBgColor(color);
  }, []);

  const handleSelectRoleFromSidebar = useCallback(
    (role: AdminRoleItem) => {
      applyRoleToDraft(role);
      setActiveSection("roles");
    },
    [applyRoleToDraft]
  );

  const handleRoleChange = async (targetUser: AdminUserItem, nextRole: SystemRole) => {
    const uid = String(targetUser.id);
    if (targetUser.role === nextRole || updatingUserId === uid) return;

    setNotice(null);
    setUpdatingUserId(uid);
    const res = await updateAdminUserRole(targetUser.id, nextRole);
    setUpdatingUserId(null);

    if (!res.ok || !res.user) {
      setNotice({
        type: "error",
        message: res.error || "Không thể thay đổi vai trò của người dùng này.",
      });
      return;
    }

    setUsers((prev) => prev.map((u) => (String(u.id) === uid ? res.user! : u)));
    const rolesRefresh = await fetchAdminRoles();
    if (rolesRefresh.ok) {
      setRoles(rolesRefresh.roles);
    }
    if (String(currentUser?.id) === uid) {
      const refreshedMe = await ensureAuthenticated();
      if (refreshedMe) setCurrentUser(refreshedMe);
    }
    setNotice({
      type: "success",
      message: `Đã cập nhật vai trò của ${targetUser.email} thành ${res.user.role}.`,
    });
  };

  const handleSaveRole = async (e: React.FormEvent) => {
    e.preventDefault();
    if (savingRole) return;
    const trimmedName = roleNameDraft.trim();
    if (!trimmedName) {
      setNotice({ type: "error", message: "Vui lòng nhập tên vai trò." });
      return;
    }

    setNotice(null);
    setSavingRole(true);

    if (roleEditorMode === "create") {
      const candidateCode = normalizeRoleCode(roleCodeDraft || trimmedName);
      if (!candidateCode) {
        setSavingRole(false);
        setNotice({ type: "error", message: "Mã vai trò chỉ được chứa chữ cái và số." });
        return;
      }

      const res = await createAdminRole({
        code: candidateCode,
        name: trimmedName,
        description: roleDescDraft.trim(),
        visibility: roleVisibilityDraft,
        features: roleFeaturesDraft,
      });
      setSavingRole(false);

      if (!res.ok || !res.role) {
        setNotice({ type: "error", message: res.error || "Không thể tạo vai trò mới." });
        return;
      }

      const nextRoles = [...roles, res.role];
      setRoles(nextRoles);
      applyRoleToDraft(res.role);
      setNotice({
        type: "success",
        message: `Đã tạo vai trò "${res.role.name}" (${res.role.code}). Bạn có thể gán vai trò này cho người dùng ngay bây giờ.`,
      });
      return;
    }

    const res = await updateAdminRole(selectedRoleCode, {
      name: trimmedName,
      description: roleDescDraft.trim(),
      visibility: roleVisibilityDraft,
      features: roleFeaturesDraft,
    });
    setSavingRole(false);

    if (!res.ok || !res.role) {
      setNotice({ type: "error", message: res.error || "Không thể cập nhật quyền của vai trò." });
      return;
    }

    setRoles((prev) => prev.map((r) => (r.code === res.role!.code ? res.role! : r)));
    applyRoleToDraft(res.role);
    if (currentUser && currentUser.role.toUpperCase() === res.role.code.toUpperCase()) {
      const refreshedMe = await ensureAuthenticated();
      if (refreshedMe) setCurrentUser(refreshedMe);
    }
    setNotice({
      type: "success",
      message: `Đã lưu cấu hình hiển thị & tính năng cho vai trò "${res.role.name}".`,
    });
  };

  const handleSaveRoleMatrix = async (updates: RoleMatrixUpdateItem[]): Promise<boolean> => {
    if (savingRole || updates.length === 0) return false;
    setNotice(null);

    // Chặn tự khoá mình: gỡ quyền vào khu quản trị khỏi vai trò đang dùng là
    // mất luôn đường vào trang này và không tự cấp lại được.
    const ownRoleCode = (currentUser?.role || "").trim().toUpperCase();
    const ownRole = roles.find((role) => role.code.trim().toUpperCase() === ownRoleCode);
    const ownRoleUpdate = updates.find(
      (item) => (item.code || "").trim().toUpperCase() === ownRoleCode
    );
    if (ownRole && ownRoleUpdate) {
      const lostKey = SELF_LOCKOUT_KEYS.find((key) => {
        const hadIt =
          ownRole.visibility.includes(key as RoleVisibilityKey) ||
          ownRole.features.includes(key as RoleFeatureKey);
        const keepsIt =
          ownRoleUpdate.visibility.includes(key as RoleVisibilityKey) ||
          ownRoleUpdate.features.includes(key as RoleFeatureKey);
        return hadIt && !keepsIt;
      });
      if (lostKey) {
        setNotice({
          type: "error",
          message:
            "Không thể tự gỡ quyền truy cập Trang Quản trị khỏi vai trò của chính mình. Nhờ quản trị viên khác thực hiện.",
        });
        return false;
      }
    }

    setSavingRole(true);

    const updatedRolesMap = new Map<string, AdminRoleItem>();
    const failedMessages: string[] = [];

    const results = await Promise.all(
      updates.map(async (item) => ({
        item,
        res: await updateAdminRole(item.code, {
          name: item.name,
          description: item.description,
          visibility: item.visibility,
          features: item.features,
        }),
      }))
    );

    for (const { item, res } of results) {
      if (res.ok && res.role) {
        updatedRolesMap.set(res.role.code, res.role);
      } else {
        failedMessages.push(`${item.name}: ${res.error || "Không thể lưu"}`);
      }
    }

    setSavingRole(false);

    if (updatedRolesMap.size > 0) {
      setRoles((prev) => prev.map((r) => updatedRolesMap.get(r.code) || r));
      const editingUpdated = updatedRolesMap.get(selectedRoleCode);
      if (editingUpdated && roleEditorMode === "edit") {
        applyRoleToDraft(editingUpdated);
      }
      if (currentUser && updatedRolesMap.has(currentUser.role.toUpperCase())) {
        const refreshedMe = await ensureAuthenticated();
        if (refreshedMe) setCurrentUser(refreshedMe);
      }
    }

    if (failedMessages.length > 0) {
      setNotice({
        type: "error",
        message: failedMessages.join(" · "),
      });
      return false;
    }

    setNotice({
      type: "success",
      message: `Đã lưu quyền hiển thị & tính năng cho ${updatedRolesMap.size} vai trò.`,
    });
    return true;
  };

  const handleDeleteRole = async (role: AdminRoleItem) => {
    if (savingRole) return;
    setNotice(null);
    setSavingRole(true);
    const res = await deleteAdminRole(role.code);
    setSavingRole(false);

    if (!res.ok) {
      setNotice({ type: "error", message: res.error || "Không thể xóa vai trò này." });
      return;
    }

    const remaining = roles.filter((r) => r.code !== role.code);
    setRoles(remaining);
    if (roleFilter === role.code) {
      setRoleFilter("ALL");
    }
    if (remaining.length > 0) {
      applyRoleToDraft(remaining[0]);
    } else {
      openCreateRoleForm();
    }
    setNotice({
      type: "success",
      message: `Đã xóa vai trò "${role.name}" (${role.code}).`,
    });
  };

  const handleSaveKey = async (provider: string) => {
    const draft = (keyDrafts[provider] || "").trim();
    if (!draft) {
      setNotice({ type: "error", message: "Vui lòng dán API key trước khi nhấn Lưu." });
      return;
    }

    setNotice(null);
    setBusyProvider(provider);
    const res = await saveAdminAiKey(provider, draft, modelDrafts[provider]);
    setBusyProvider(null);

    if (!res.ok || !res.provider) {
      setNotice({ type: "error", message: res.error || "Không thể lưu API key." });
      return;
    }

    setProviders((prev) => prev.map((p) => (p.provider === provider ? res.provider! : p)));
    setKeyDrafts((prev) => ({ ...prev, [provider]: "" }));
    setRevealedDrafts((prev) => ({ ...prev, [provider]: false }));
    setProviderTestFeedback((prev) => {
      const next = { ...prev };
      delete next[provider];
      return next;
    });
    setNotice({
      type: "success",
      message: `Đã mã hóa và lưu API key cho ${res.provider.displayName} (${res.provider.keyHint}). Hệ thống áp dụng ngay lập tức.`,
    });
  };

  const handleTestKey = async (provider: string) => {
    setNotice(null);
    setBusyProvider(provider);
    const draft = (keyDrafts[provider] || "").trim();
    const res = await testAdminAiKey(provider, draft || undefined);
    setBusyProvider(null);

    setProviderTestFeedback((prev) => ({
      ...prev,
      [provider]: { ok: res.ok, message: res.message },
    }));

    if (!draft) {
      await fetchAdminAiKeys().then((refreshed) => {
        if (refreshed.ok) setProviders(refreshed.providers);
      });
    }
  };

  const handleDeleteKey = async (provider: string, displayName: string) => {
    setNotice(null);
    setBusyProvider(provider);
    const res = await deleteAdminAiKey(provider);
    setBusyProvider(null);

    if (!res.ok || !res.provider) {
      setNotice({ type: "error", message: res.error || "Không thể gỡ khóa đã lưu." });
      return;
    }

    setProviders((prev) => prev.map((p) => (p.provider === provider ? res.provider! : p)));
    setProviderTestFeedback((prev) => {
      const next = { ...prev };
      delete next[provider];
      return next;
    });
    setNotice({
      type: "success",
      message:
        res.provider.source === "ENV"
          ? `Đã gỡ API key trên Web cho ${displayName}; hệ thống tự quay lại dùng biến .env.`
          : `Đã xóa API key của ${displayName}.`,
    });
  };

  if (!authChecked) {
    return (
      <div className="min-h-screen bg-[#f4f6f8] dark:bg-slate-950 flex flex-col items-center justify-center text-slate-600 dark:text-slate-300 gap-3">
        <Loader2 className="w-7 h-7 animate-spin text-indigo-600" />
        <p className="text-sm font-medium">Đang xác thực quyền Quản trị viên...</p>
      </div>
    );
  }

  if (!currentUser || !isAdminUser(currentUser)) {
    return (
      <div className="min-h-screen bg-[#f4f6f8] dark:bg-slate-950 flex items-center justify-center p-6">
        <div className="max-w-md w-full bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl p-6 shadow-xl text-center space-y-4">
          <div className="w-12 h-12 rounded-2xl bg-rose-50 dark:bg-rose-950/50 border border-rose-200 dark:border-rose-800 flex items-center justify-center mx-auto text-rose-600">
            <ShieldCheck className="w-6 h-6" />
          </div>
          <h1 className="text-lg font-bold text-slate-900 dark:text-white">
            Không có quyền truy cập trang Quản trị
          </h1>
          <p className="text-sm text-slate-600 dark:text-slate-400">
            Khu vực này chỉ dành cho tài khoản có vai trò <span className="font-semibold">ADMIN</span>.
          </p>
          <button
            type="button"
            onClick={() => router.push("/")}
            className="inline-flex items-center gap-2 px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-sm font-semibold transition cursor-pointer"
          >
            <ArrowLeft className="w-4 h-4" />
            <span>Quay lại Studio</span>
          </button>
        </div>
      </div>
    );
  }

  const isSystemAdminCaller = (currentUser.role || "").trim().toUpperCase() === "ADMIN";

  return (
    <div
      className="min-h-screen bg-[#f4f6f8] dark:bg-slate-950 text-slate-800 dark:text-slate-100 flex flex-col transition-colors duration-300"
      style={{ backgroundColor: themeBgColor }}
    >
      <AdminHeader
        user={currentUser}
        activeSection={activeSection}
        isRefreshing={loadingUsers || loadingKeys}
        onRefresh={loadAllAdminData}
        isSidebarOpen={mobileSidebarOpen}
        onToggleSidebar={() => setMobileSidebarOpen((prev) => !prev)}
        themeColor={themeBgColor}
        onThemeColorChange={handleThemeColorChange}
        onUserUpdate={(updatedUser) => setCurrentUser(updatedUser)}
      />

      <div className="flex-1 flex flex-col lg:flex-row w-full">
        <AdminSidebar
          activeSection={activeSection}
          onSelectSection={setActiveSection}
          onCreateRole={openCreateRoleForm}
          roles={roles}
          selectedRoleCode={selectedRoleCode}
          onSelectRole={handleSelectRoleFromSidebar}
          usersCount={users.length}
          rolesCount={roles.length || ADMIN_ROLE_OPTIONS.length}
          featuresCount={totalCatalogCount}
          configuredProvidersCount={configuredProvidersCount}
          totalProvidersCount={providers.length || 4}
          isOpenMobile={mobileSidebarOpen}
          onCloseMobile={() => setMobileSidebarOpen(false)}
        />

        <main className="flex-1 min-w-0 w-full p-4 sm:p-6 lg:p-8 space-y-5">
          {/* Global Feedback Banner */}
          {notice && (
            <div
              role="alert"
              className={`px-4 py-3 rounded-xl border flex items-center justify-between gap-3 text-sm ${
                notice.type === "success"
                  ? "bg-emerald-50 dark:bg-emerald-950/40 border-emerald-200 dark:border-emerald-800 text-emerald-800 dark:text-emerald-200"
                  : "bg-rose-50 dark:bg-rose-950/40 border-rose-200 dark:border-rose-800 text-rose-800 dark:text-rose-200"
              }`}
            >
              <div className="flex items-center gap-2.5">
                {notice.type === "success" ? (
                  <CheckCircle2 className="w-4 h-4 shrink-0" />
                ) : (
                  <AlertCircle className="w-4 h-4 shrink-0" />
                )}
                <span className="font-medium">{notice.message}</span>
              </div>
              <button
                type="button"
                onClick={() => setNotice(null)}
                className="text-xs font-semibold opacity-70 hover:opacity-100 px-2 py-0.5 rounded cursor-pointer shrink-0"
              >
                Đóng
              </button>
            </div>
          )}

          {/* SECTION 1: Users Management + Side-by-Side Roles & Features Overview */}
          {activeSection === "users" && (
            <section className="space-y-5">
              {/* Compact Operational Summary Row */}
              <div className="grid grid-cols-2 xl:grid-cols-4 gap-3.5">
                <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 shadow-sm flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <p className="text-xs font-semibold text-slate-500 dark:text-slate-400 truncate">
                      Tổng tài khoản
                    </p>
                    <p className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-0.5">
                      {users.length}
                    </p>
                    <p className="text-[11px] text-emerald-600 dark:text-emerald-400 font-medium mt-0.5 tabular-nums">
                      {userSummary.activeCount} đang hoạt động
                    </p>
                  </div>
                  <div className="w-10 h-10 rounded-xl bg-indigo-50 dark:bg-indigo-950/60 text-indigo-600 dark:text-indigo-400 flex items-center justify-center shrink-0">
                    <Users className="w-5 h-5" />
                  </div>
                </div>

                <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 shadow-sm flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <p className="text-xs font-semibold text-slate-500 dark:text-slate-400 truncate">
                      Vai trò (Role)
                    </p>
                    <p className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-0.5">
                      {roles.length || ADMIN_ROLE_OPTIONS.length}
                    </p>
                    <p className="text-[11px] text-indigo-600 dark:text-indigo-400 font-medium mt-0.5 tabular-nums">
                      {userSummary.customRolesCount} tùy chỉnh · {userSummary.adminCount} Admin
                    </p>
                  </div>
                  <div className="w-10 h-10 rounded-xl bg-violet-50 dark:bg-violet-950/60 text-violet-600 dark:text-violet-400 flex items-center justify-center shrink-0">
                    <Shield className="w-5 h-5" />
                  </div>
                </div>

                <button
                  type="button"
                  onClick={() => setActiveSection("features")}
                  className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 hover:border-indigo-300 dark:hover:border-indigo-700 rounded-2xl p-4 shadow-sm flex items-center justify-between gap-3 text-left transition cursor-pointer"
                >
                  <div className="min-w-0">
                    <p className="text-xs font-semibold text-slate-500 dark:text-slate-400 truncate">
                      Quyền &amp; Tính năng
                    </p>
                    <p className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-0.5">
                      {totalCatalogCount}
                    </p>
                    <p className="text-[11px] text-indigo-600 dark:text-indigo-400 font-semibold mt-0.5 inline-flex items-center gap-1">
                      <span>Xem &amp; bật tắt quyền</span>
                      <ArrowRight className="w-3 h-3" />
                    </p>
                  </div>
                  <div className="w-10 h-10 rounded-xl bg-emerald-50 dark:bg-emerald-950/60 text-emerald-600 dark:text-emerald-400 flex items-center justify-center shrink-0">
                    <LayoutGrid className="w-5 h-5" />
                  </div>
                </button>

                <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 shadow-sm flex items-center justify-between gap-3">
                  <div className="min-w-0">
                    <p className="text-xs font-semibold text-slate-500 dark:text-slate-400 truncate">
                      Dung lượng lưu trữ
                    </p>
                    <p className="text-xl font-bold text-slate-900 dark:text-white tabular-nums mt-0.5">
                      {formatBytesCompact(userSummary.totalStorageUsed)}
                    </p>
                    <p className="text-[11px] text-slate-500 dark:text-slate-400 font-medium mt-0.5 tabular-nums">
                      AI Key: {configuredProvidersCount}/{providers.length || 4} sẵn sàng
                    </p>
                  </div>
                  <div className="w-10 h-10 rounded-xl bg-amber-50 dark:bg-amber-950/60 text-amber-600 dark:text-amber-400 flex items-center justify-center shrink-0">
                    <HardDrive className="w-5 h-5" />
                  </div>
                </div>
              </div>

              {/* Balanced 2-column Workspace: Left Users Table + Right Quick Role & Feature Panel */}
              <div className="grid grid-cols-1 xl:grid-cols-12 gap-5 items-start">
                {/* Users Table */}
                <div className="xl:col-span-8 bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl shadow-sm overflow-hidden">
                  <div className="p-4 sm:px-5 border-b border-slate-200/80 dark:border-white/10 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                    <div>
                      <h2 className="text-base font-bold text-slate-900 dark:text-white">
                        Danh sách tài khoản ({filteredUsers.length}/{users.length})
                      </h2>
                      <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                        Đổi trực tiếp Role của từng user ngay trên bảng. Hệ thống bảo vệ không cho hạ quyền Admin cuối cùng.
                      </p>
                    </div>

                    <div className="flex flex-wrap items-center gap-2 shrink-0">
                      <div className="relative">
                        <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                        <input
                          type="text"
                          value={userSearch}
                          onChange={(e) => setUserSearch(e.target.value)}
                          placeholder="Tìm email hoặc họ tên..."
                          className="pl-9 pr-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-xs text-slate-800 dark:text-slate-100 placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-indigo-500 w-48 sm:w-52"
                        />
                      </div>

                      <select
                        aria-label="Lọc theo vai trò"
                        value={roleFilter}
                        onChange={(e) => setRoleFilter(e.target.value)}
                        className="px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-xs font-semibold text-slate-700 dark:text-slate-200 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                      >
                        <option value="ALL">Tất cả vai trò</option>
                        {(roles.length > 0
                          ? roles.map((r) => ({ value: r.code, label: r.name }))
                          : ADMIN_ROLE_OPTIONS.map((o) => ({ value: o.value, label: o.value }))
                        ).map((opt) => (
                          <option key={opt.value} value={opt.value}>
                            {opt.value}
                          </option>
                        ))}
                      </select>
                    </div>
                  </div>

                  <div className="overflow-x-auto">
                    <table className="w-full text-left border-collapse">
                      <thead>
                        <tr className="bg-slate-50/80 dark:bg-white/5 border-b border-slate-200 dark:border-white/10 text-xs font-semibold text-slate-600 dark:text-slate-400 uppercase tracking-wider">
                          <th className="py-3 px-4">Người dùng</th>
                          <th className="py-3 px-3">Vai trò (Role)</th>
                          <th className="py-3 px-3">Trạng thái</th>
                          <th className="py-3 px-3">Dung lượng</th>
                          <th className="py-3 px-4">Đăng nhập</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100 dark:divide-white/5 text-xs">
                        {loadingUsers && users.length === 0 ? (
                          <tr>
                            <td colSpan={5} className="py-12 text-center text-slate-500">
                              <Loader2 className="w-5 h-5 animate-spin inline-block mr-2 text-indigo-600" />
                              Đang tải danh sách người dùng...
                            </td>
                          </tr>
                        ) : filteredUsers.length === 0 ? (
                          <tr>
                            <td colSpan={5} className="py-10 text-center text-slate-500 space-y-2">
                              <p>Không tìm thấy tài khoản nào khớp bộ lọc.</p>
                              {(userSearch || roleFilter !== "ALL") && (
                                <button
                                  type="button"
                                  onClick={() => {
                                    setUserSearch("");
                                    setRoleFilter("ALL");
                                  }}
                                  className="text-xs font-semibold text-indigo-600 hover:underline cursor-pointer"
                                >
                                  Xóa bộ lọc
                                </button>
                              )}
                            </td>
                          </tr>
                        ) : (
                          filteredUsers.map((u) => {
                            const uid = String(u.id);
                            const isSelf = String(currentUser.id) === uid;
                            const isBusy = updatingUserId === uid;
                            const initial = (u.full_name || u.email || "U")
                              .trim()
                              .charAt(0)
                              .toUpperCase();
                            const assignableRoles =
                              roles.length > 0
                                ? roles.map((r) => ({ value: r.code, label: `${r.name}` }))
                                : ADMIN_ROLE_OPTIONS.map((o) => ({
                                    value: o.value,
                                    label: o.label,
                                  }));
                            const roleExistsInList = assignableRoles.some(
                              (r) => r.value.toUpperCase() === (u.role || "").toUpperCase()
                            );
                            const usedBytes = u.storage_used_bytes || 0;
                            const limitBytes = u.storage_limit_bytes || 0;
                            const pct =
                              limitBytes > 0
                                ? Math.min(100, Math.round((usedBytes / limitBytes) * 100))
                                : 0;

                            return (
                              <tr
                                key={uid}
                                className="hover:bg-slate-50/70 dark:hover:bg-white/[0.02] transition-colors"
                              >
                                <td className="py-3 px-4">
                                  <div className="flex items-center gap-2.5">
                                    <div
                                      className={`w-8 h-8 rounded-full flex items-center justify-center text-xs font-bold text-white shrink-0 ${
                                        u.role === "ADMIN" ? "bg-indigo-600" : "bg-emerald-600"
                                      }`}
                                    >
                                      {initial}
                                    </div>
                                    <div className="min-w-0">
                                      <div className="font-semibold text-slate-900 dark:text-white flex items-center gap-1.5">
                                        <span className="truncate">{u.full_name || u.email}</span>
                                        {isSelf && (
                                          <span className="text-[10px] font-bold px-1.5 py-0.5 rounded bg-indigo-100 dark:bg-indigo-900/60 text-indigo-700 dark:text-indigo-300 shrink-0">
                                            Bạn
                                          </span>
                                        )}
                                      </div>
                                      <div className="text-[11px] text-slate-500 dark:text-slate-400 font-mono truncate">
                                        {u.email}
                                      </div>
                                    </div>
                                  </div>
                                </td>

                                <td className="py-3 px-3">
                                  <div className="flex items-center gap-1.5">
                                    <select
                                      aria-label={`Vai trò của ${u.email}`}
                                      value={u.role}
                                      disabled={isBusy}
                                      onChange={(e) =>
                                        handleRoleChange(u, e.target.value as SystemRole)
                                      }
                                      className={`px-2.5 py-1.5 rounded-lg border text-xs font-semibold focus:outline-none focus:ring-2 focus:ring-indigo-500 transition cursor-pointer ${
                                        u.role === "ADMIN"
                                          ? "bg-indigo-50 dark:bg-indigo-950/60 border-indigo-200 dark:border-indigo-700 text-indigo-800 dark:text-indigo-200"
                                          : u.role === "INSTRUCTOR"
                                          ? "bg-emerald-50 dark:bg-emerald-950/50 border-emerald-200 dark:border-emerald-800 text-emerald-800 dark:text-emerald-200"
                                          : u.role === "EDITOR"
                                          ? "bg-amber-50 dark:bg-amber-950/50 border-amber-200 dark:border-amber-800 text-amber-800 dark:text-amber-200"
                                          : u.role === "VIEWER"
                                          ? "bg-slate-100 dark:bg-white/10 border-slate-200 dark:border-white/15 text-slate-700 dark:text-slate-200"
                                          : "bg-violet-50 dark:bg-violet-950/50 border-violet-200 dark:border-violet-800 text-violet-800 dark:text-violet-200"
                                      } disabled:opacity-60`}
                                    >
                                      {!roleExistsInList && (
                                        <option value={u.role}>{u.role}</option>
                                      )}
                                      {assignableRoles.map((opt) => (
                                        <option key={opt.value} value={opt.value}>
                                          {opt.label}
                                        </option>
                                      ))}
                                    </select>
                                    {isBusy && (
                                      <Loader2 className="w-3.5 h-3.5 animate-spin text-indigo-600 shrink-0" />
                                    )}
                                  </div>
                                </td>

                                <td className="py-3 px-3">
                                  <span
                                    className={`inline-flex items-center px-2.5 py-0.5 rounded-full text-[11px] font-semibold whitespace-nowrap ${
                                      u.is_active !== false
                                        ? "bg-emerald-50 dark:bg-emerald-950/50 text-emerald-700 dark:text-emerald-300 border border-emerald-200/80 dark:border-emerald-800"
                                        : "bg-rose-50 dark:bg-rose-950/50 text-rose-700 dark:text-rose-300 border border-rose-200/80 dark:border-rose-800"
                                    }`}
                                  >
                                    {u.is_active !== false ? "Hoạt động" : "Tạm khóa"}
                                  </span>
                                </td>

                                <td className="py-3 px-3">
                                  <div className="space-y-1 min-w-[110px]">
                                    <div className="font-mono text-[11px] tabular-nums text-slate-600 dark:text-slate-300 whitespace-nowrap">
                                      {formatBytesCompact(usedBytes)} /{" "}
                                      {formatBytesCompact(limitBytes)}
                                    </div>
                                    <div className="w-full h-1.5 rounded-full bg-slate-100 dark:bg-white/10 overflow-hidden">
                                      <div
                                        className="h-full bg-indigo-500 rounded-full"
                                        style={{ width: `${pct}%` }}
                                      />
                                    </div>
                                  </div>
                                </td>

                                <td className="py-3 px-4 font-mono text-[11px] tabular-nums text-slate-500 dark:text-slate-400 whitespace-nowrap">
                                  {u.last_login_at
                                    ? new Date(u.last_login_at).toLocaleString("vi-VN")
                                    : "Chưa đăng nhập"}
                                </td>
                              </tr>
                            );
                          })
                        )}
                      </tbody>
                    </table>
                  </div>
                </div>

                {/* Right Panel: Quick Role Overview & Feature Management Entry */}
                <aside className="xl:col-span-4 bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 sm:p-5 shadow-sm space-y-4">
                  <div className="flex items-start justify-between gap-2">
                    <div>
                      <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                        Role &amp; Phân quyền nhanh
                      </h3>
                      <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                        Bấm vào vai trò để tùy chỉnh quyền hoặc chuyển sang mục Quản lý Tính năng.
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={openCreateRoleForm}
                      className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-sm transition cursor-pointer shrink-0"
                    >
                      <Plus className="w-3.5 h-3.5" />
                      <span>Thêm Role</span>
                    </button>
                  </div>

                  <div className="space-y-2.5">
                    {roles.map((role) => {
                      const enabledTotal = role.visibility.length + role.features.length;
                      const pct = Math.round((enabledTotal / Math.max(1, totalCatalogCount)) * 100);
                      return (
                        <button
                          key={role.code}
                          type="button"
                          onClick={() => handleSelectRoleFromSidebar(role)}
                          className="w-full text-left p-3 rounded-xl border border-slate-200/80 dark:border-white/10 hover:border-indigo-300 dark:hover:border-indigo-700 hover:bg-slate-50/70 dark:hover:bg-white/[0.03] transition cursor-pointer space-y-2"
                        >
                          <div className="flex items-center justify-between gap-2">
                            <span className="text-xs font-bold text-slate-900 dark:text-white truncate">
                              {role.name}
                            </span>
                            <span className="text-[11px] font-mono font-semibold text-indigo-600 dark:text-indigo-400 tabular-nums shrink-0">
                              {role.userCount} user
                            </span>
                          </div>
                          <div className="flex items-center justify-between text-[11px] text-slate-500 dark:text-slate-400 tabular-nums">
                            <span>
                              Hiển thị {role.visibility.length}/{VISIBILITY_CATALOG.length} · Tính năng{" "}
                              {role.features.length}/{FEATURE_CATALOG.length}
                            </span>
                            <span className="font-semibold text-slate-700 dark:text-slate-300">
                              {pct}%
                            </span>
                          </div>
                          <div className="w-full h-1.5 rounded-full bg-slate-100 dark:bg-white/10 overflow-hidden">
                            <div
                              className="h-full bg-indigo-500 rounded-full"
                              style={{ width: `${pct}%` }}
                            />
                          </div>
                        </button>
                      );
                    })}
                  </div>

                  <div className="pt-2 border-t border-slate-100 dark:border-white/10 flex flex-wrap items-center justify-between gap-2">
                    <button
                      type="button"
                      onClick={() => setActiveSection("features")}
                      className="w-full inline-flex items-center justify-center gap-1.5 px-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 hover:bg-slate-100 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer"
                    >
                      <LayoutGrid className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
                      <span>Quản lý Tính năng</span>
                    </button>
                  </div>
                </aside>
              </div>
            </section>
          )}

          {/* SECTION 2: Add Role & Detailed Role Configuration */}
          {activeSection === "roles" && (
            <section className="space-y-4">
              <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 sm:p-5 shadow-sm flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <div>
                  <h2 className="text-base sm:text-lg font-bold text-slate-900 dark:text-white">
                    Thêm mới &amp; Quản lý chi tiết Role
                  </h2>
                  <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                    Tạo vai trò tùy chỉnh hoặc chọn vai trò bên trái để bật tắt màn hình hiển thị và tính năng chi tiết.
                  </p>
                </div>

                <div className="flex flex-wrap items-center gap-2 shrink-0">
                  <button
                    type="button"
                    onClick={() => setActiveSection("features")}
                    className="inline-flex items-center gap-1.5 px-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer"
                  >
                    <LayoutGrid className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
                    <span>Quản lý Tính năng</span>
                  </button>

                  <button
                    type="button"
                    onClick={openCreateRoleForm}
                    className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-sm transition cursor-pointer"
                  >
                    <Plus className="w-3.5 h-3.5" />
                    <span>Tạo Role mới</span>
                  </button>
                </div>
              </div>

              <div className="grid grid-cols-1 xl:grid-cols-12 gap-5 items-start">
                {/* Left Column: Existing Roles List */}
                <aside className="xl:col-span-4 bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 shadow-sm space-y-3">
                  <div className="flex items-center justify-between">
                    <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                      Danh sách Vai trò ({roles.length})
                    </h3>
                    <button
                      type="button"
                      onClick={openCreateRoleForm}
                      className="text-xs font-semibold text-indigo-600 dark:text-indigo-400 hover:underline inline-flex items-center gap-1 cursor-pointer"
                    >
                      <Plus className="w-3.5 h-3.5" />
                      <span>Tạo mới</span>
                    </button>
                  </div>

                  <div className="space-y-2">
                    {roles.map((role) => {
                      const isSelected =
                        roleEditorMode === "edit" && selectedRoleCode === role.code;
                      return (
                        <button
                          key={role.code}
                          type="button"
                          onClick={() => applyRoleToDraft(role)}
                          className={`w-full text-left p-3 rounded-xl border transition cursor-pointer space-y-1.5 ${
                            isSelected
                              ? "border-indigo-500 bg-indigo-50/70 dark:bg-indigo-950/40 dark:border-indigo-500"
                              : "border-slate-200 dark:border-white/10 hover:bg-slate-50 dark:hover:bg-white/[0.03]"
                          }`}
                        >
                          <div className="flex items-center justify-between gap-2">
                            <span className="text-sm font-bold text-slate-900 dark:text-white truncate">
                              {role.name}
                            </span>
                            <span
                              className={`shrink-0 px-2 py-0.5 rounded-full text-[10px] font-semibold border ${
                                role.systemDefault
                                  ? "bg-slate-100 dark:bg-white/10 text-slate-600 dark:text-slate-300 border-slate-200 dark:border-white/10"
                                  : "bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border-indigo-200 dark:border-indigo-800"
                              }`}
                            >
                              {role.systemDefault ? "Mặc định" : "Tùy chỉnh"}
                            </span>
                          </div>

                          <div className="flex items-center justify-between text-xs text-slate-500 dark:text-slate-400">
                            <span className="font-mono">{role.code}</span>
                            <span className="tabular-nums font-medium">
                              {role.userCount} tài khoản
                            </span>
                          </div>

                          <div className="text-[11px] text-slate-600 dark:text-slate-400 tabular-nums">
                            Hiển thị: {role.visibility.length}/{VISIBILITY_CATALOG.length} · Tính
                            năng: {role.features.length}/{FEATURE_CATALOG.length}
                          </div>
                        </button>
                      );
                    })}
                  </div>
                </aside>

                {/* Right Column: Role Builder & Permission Checkboxes */}
                <form
                  onSubmit={handleSaveRole}
                  className="xl:col-span-8 bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-5 shadow-sm space-y-6"
                >
                  {(() => {
                    const editingRole =
                      roleEditorMode === "edit"
                        ? roles.find((r) => r.code === selectedRoleCode)
                        : undefined;
                    const isLockedAdmin =
                      roleEditorMode === "edit" && selectedRoleCode === "ADMIN";
                    const canDeleteCurrent =
                      roleEditorMode === "edit" && editingRole && !editingRole.systemDefault;

                    return (
                      <>
                        <div className="flex flex-wrap items-start justify-between gap-3 border-b border-slate-100 dark:border-white/10 pb-4">
                          <div className="flex items-center gap-2.5">
                            <div className="w-9 h-9 rounded-xl bg-indigo-50 dark:bg-indigo-950/60 border border-indigo-200 dark:border-indigo-800 flex items-center justify-center text-indigo-600 dark:text-indigo-400">
                              <Shield className="w-4 h-4" />
                            </div>
                            <div>
                              <h3 className="text-base font-bold text-slate-900 dark:text-white">
                                {roleEditorMode === "create"
                                  ? "Tạo Role mới & Phân quyền chi tiết"
                                  : `Cấu hình Role: ${editingRole?.name || selectedRoleCode}`}
                              </h3>
                              <p className="text-xs text-slate-500 dark:text-slate-400">
                                Tích chọn các màn hình Role này được phép nhìn thấy và các tính năng được phép thao tác.
                              </p>
                            </div>
                          </div>

                          {editingRole && (
                            <span className="px-2.5 py-1 rounded-full text-xs font-semibold bg-slate-100 dark:bg-white/10 text-slate-700 dark:text-slate-200 tabular-nums">
                              Đang gán cho {editingRole.userCount} người dùng
                            </span>
                          )}
                        </div>

                        {isLockedAdmin && (
                          <div className="px-3.5 py-2.5 rounded-xl border border-indigo-200 dark:border-indigo-800 bg-indigo-50/70 dark:bg-indigo-950/40 text-xs text-indigo-800 dark:text-indigo-200 flex items-center gap-2">
                            <Lock className="w-4 h-4 shrink-0" />
                            <span>
                              Vai trò <strong>ADMIN</strong> mặc định luôn giữ toàn quyền hệ thống để tránh vô tình khóa quyền truy cập Trang Quản trị.
                            </span>
                          </div>
                        )}

                        {/* Role Identity Fields */}
                        <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                          <div>
                            <label
                              htmlFor="role-name-input"
                              className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1"
                            >
                              Tên vai trò <span className="text-rose-500">*</span>
                            </label>
                            <input
                              id="role-name-input"
                              type="text"
                              value={roleNameDraft}
                              onChange={(e) => {
                                const nextName = e.target.value;
                                setRoleNameDraft(nextName);
                                if (roleEditorMode === "create" && !roleCodeDirty) {
                                  setRoleCodeDraft(normalizeRoleCode(nextName));
                                }
                              }}
                              placeholder="Ví dụ: Trợ giảng AI, Kiểm duyệt bài giảng"
                              className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-sm text-slate-800 dark:text-slate-100 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                            />
                          </div>

                          <div>
                            <label
                              htmlFor="role-code-input"
                              className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1"
                            >
                              Mã vai trò (tự chuẩn hóa)
                            </label>
                            <input
                              id="role-code-input"
                              type="text"
                              value={roleCodeDraft}
                              disabled={roleEditorMode === "edit"}
                              onChange={(e) => {
                                setRoleCodeDirty(true);
                                setRoleCodeDraft(normalizeRoleCode(e.target.value));
                              }}
                              placeholder="VD: TRO_GIANG_AI"
                              className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-sm font-mono text-slate-800 dark:text-slate-100 focus:outline-none focus:ring-2 focus:ring-indigo-500 disabled:opacity-60 disabled:cursor-not-allowed"
                            />
                          </div>

                          <div className="sm:col-span-2">
                            <label
                              htmlFor="role-desc-input"
                              className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1"
                            >
                              Mô tả phạm vi vai trò
                            </label>
                            <input
                              id="role-desc-input"
                              type="text"
                              value={roleDescDraft}
                              onChange={(e) => setRoleDescDraft(e.target.value)}
                              placeholder="Mô tả ngắn nhiệm vụ của vai trò này trong Studio..."
                              className="w-full px-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-sm text-slate-800 dark:text-slate-100 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                            />
                          </div>
                        </div>

                        {/* Group 1: Visibility */}
                        <div className="space-y-3">
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <div className="flex items-center gap-2">
                              <LayoutGrid className="w-4 h-4 text-indigo-600 dark:text-indigo-400" />
                              <h4 className="text-sm font-bold text-slate-900 dark:text-white">
                                Quyền hiển thị giao diện (Hiển thị cái gì)
                              </h4>
                              <span className="px-2 py-0.5 rounded-full bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 text-xs font-mono tabular-nums">
                                {roleVisibilityDraft.length}/{VISIBILITY_CATALOG.length}
                              </span>
                            </div>

                            {!isLockedAdmin && (
                              <div className="flex items-center gap-3 text-xs font-semibold">
                                <button
                                  type="button"
                                  onClick={() =>
                                    setRoleVisibilityDraft(
                                      ALL_VISIBILITY_KEYS.filter(
                                        (k) =>
                                          isSystemAdminCaller ||
                                          hasVisibilityPermission(currentUser, k) ||
                                          Boolean(editingRole?.visibility.includes(k))
                                      )
                                    )
                                  }
                                  className="text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer"
                                >
                                  Chọn tất cả
                                </button>
                                <button
                                  type="button"
                                  onClick={() =>
                                    setRoleVisibilityDraft((prev) =>
                                      prev.filter((key) =>
                                        isSelfLockoutCell(selectedRoleCode, currentUser.role, key)
                                      )
                                    )
                                  }
                                  className="text-slate-500 hover:text-slate-800 dark:hover:text-slate-200 hover:underline cursor-pointer"
                                >
                                  Bỏ chọn hết
                                </button>
                              </div>
                            )}
                          </div>

                          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                            {VISIBILITY_CATALOG.map((item) => {
                              const checked = roleVisibilityDraft.includes(item.key);
                              const callerCanGrant =
                                isSystemAdminCaller ||
                                hasVisibilityPermission(currentUser, item.key);
                              const wasGrantedInRole = Boolean(
                                editingRole?.visibility.includes(item.key)
                              );
                              const disabled =
                                isLockedAdmin ||
                                isSelfLockoutCell(editingRole?.code ?? "", currentUser.role, item.key) ||
                                (!callerCanGrant && !wasGrantedInRole);

                              return (
                                <label
                                  key={item.key}
                                  className={`flex items-start gap-3 p-3 rounded-xl border transition select-none ${
                                    disabled ? "cursor-not-allowed opacity-80" : "cursor-pointer"
                                  } ${
                                    checked
                                      ? "border-indigo-300 dark:border-indigo-700 bg-indigo-50/50 dark:bg-indigo-950/30"
                                      : "border-slate-200 dark:border-white/10 hover:bg-slate-50 dark:hover:bg-white/[0.02]"
                                  }`}
                                >
                                  <input
                                    type="checkbox"
                                    checked={checked}
                                    disabled={disabled}
                                    onChange={() =>
                                      setRoleVisibilityDraft((prev) =>
                                        togglePermissionKey(prev, item.key)
                                      )
                                    }
                                    className="mt-0.5 h-4 w-4 rounded border-slate-300 text-indigo-600 focus:ring-indigo-500 cursor-pointer disabled:cursor-not-allowed"
                                  />
                                  <div className="min-w-0">
                                    <div className="text-xs font-bold text-slate-900 dark:text-white">
                                      {item.label}
                                    </div>
                                    <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5 leading-relaxed">
                                      {item.description}
                                    </p>
                                  </div>
                                </label>
                              );
                            })}
                          </div>
                        </div>

                        {/* Group 2: Features */}
                        <div className="space-y-3">
                          <div className="flex flex-wrap items-center justify-between gap-2">
                            <div className="flex items-center gap-2">
                              <SlidersHorizontal className="w-4 h-4 text-emerald-600 dark:text-emerald-400" />
                              <h4 className="text-sm font-bold text-slate-900 dark:text-white">
                                Quyền sử dụng tính năng (Làm được gì)
                              </h4>
                              <span className="px-2 py-0.5 rounded-full bg-emerald-50 dark:bg-emerald-950/60 text-emerald-700 dark:text-emerald-300 text-xs font-mono tabular-nums">
                                {roleFeaturesDraft.length}/{FEATURE_CATALOG.length}
                              </span>
                            </div>

                            {!isLockedAdmin && (
                              <div className="flex items-center gap-3 text-xs font-semibold">
                                <button
                                  type="button"
                                  onClick={() =>
                                    setRoleFeaturesDraft(
                                      ALL_FEATURE_KEYS.filter(
                                        (k) =>
                                          isSystemAdminCaller ||
                                          hasFeaturePermission(currentUser, k) ||
                                          Boolean(editingRole?.features.includes(k))
                                      )
                                    )
                                  }
                                  className="text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer"
                                >
                                  Chọn tất cả
                                </button>
                                <button
                                  type="button"
                                  onClick={() =>
                                    setRoleFeaturesDraft((prev) =>
                                      prev.filter((key) =>
                                        isSelfLockoutCell(selectedRoleCode, currentUser.role, key)
                                      )
                                    )
                                  }
                                  className="text-slate-500 hover:text-slate-800 dark:hover:text-slate-200 hover:underline cursor-pointer"
                                >
                                  Bỏ chọn hết
                                </button>
                              </div>
                            )}
                          </div>

                          <div className="grid grid-cols-1 sm:grid-cols-2 gap-2.5">
                            {FEATURE_CATALOG.map((item) => {
                              const checked = roleFeaturesDraft.includes(item.key);
                              const callerCanGrant =
                                isSystemAdminCaller ||
                                hasFeaturePermission(currentUser, item.key);
                              const wasGrantedInRole = Boolean(
                                editingRole?.features.includes(item.key)
                              );
                              const disabled =
                                isLockedAdmin ||
                                isSelfLockoutCell(editingRole?.code ?? "", currentUser.role, item.key) ||
                                (!callerCanGrant && !wasGrantedInRole);

                              return (
                                <label
                                  key={item.key}
                                  className={`flex items-start gap-3 p-3 rounded-xl border transition select-none ${
                                    disabled ? "cursor-not-allowed opacity-80" : "cursor-pointer"
                                  } ${
                                    checked
                                      ? "border-emerald-300 dark:border-emerald-700 bg-emerald-50/45 dark:bg-emerald-950/25"
                                      : "border-slate-200 dark:border-white/10 hover:bg-slate-50 dark:hover:bg-white/[0.02]"
                                  }`}
                                >
                                  <input
                                    type="checkbox"
                                    checked={checked}
                                    disabled={disabled}
                                    onChange={() =>
                                      setRoleFeaturesDraft((prev) =>
                                        togglePermissionKey(prev, item.key)
                                      )
                                    }
                                    className="mt-0.5 h-4 w-4 rounded border-slate-300 text-emerald-600 focus:ring-emerald-500 cursor-pointer disabled:cursor-not-allowed"
                                  />
                                  <div className="min-w-0">
                                    <div className="text-xs font-bold text-slate-900 dark:text-white">
                                      {item.label}
                                    </div>
                                    <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5 leading-relaxed">
                                      {item.description}
                                    </p>
                                  </div>
                                </label>
                              );
                            })}
                          </div>
                        </div>

                        {/* Actions */}
                        <div className="flex flex-wrap items-center justify-between gap-3 pt-4 border-t border-slate-100 dark:border-white/10">
                          <div className="flex flex-wrap items-center gap-2">
                            <button
                              type="submit"
                              disabled={savingRole}
                              className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-sm transition cursor-pointer disabled:opacity-50"
                            >
                              {savingRole ? (
                                <Loader2 className="w-3.5 h-3.5 animate-spin" />
                              ) : (
                                <Save className="w-3.5 h-3.5" />
                              )}
                              <span>
                                {roleEditorMode === "create"
                                  ? "Tạo Role & Áp dụng quyền"
                                  : "Lưu cấu hình Role"}
                              </span>
                            </button>

                            <button
                              type="button"
                              disabled={savingRole}
                              onClick={() => {
                                if (editingRole) {
                                  applyRoleToDraft(editingRole);
                                } else {
                                  openCreateRoleForm();
                                }
                              }}
                              className="px-3.5 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer"
                            >
                              Đặt lại
                            </button>
                          </div>

                          {canDeleteCurrent && editingRole && (
                            <button
                              type="button"
                              disabled={savingRole || editingRole.userCount > 0}
                              onClick={() => handleDeleteRole(editingRole)}
                              title={
                                editingRole.userCount > 0
                                  ? `Còn ${editingRole.userCount} người dùng đang giữ vai trò này`
                                  : `Xóa vai trò ${editingRole.code}`
                              }
                              className="inline-flex items-center gap-1.5 px-3 py-2 rounded-xl text-rose-600 hover:bg-rose-50 dark:hover:bg-rose-950/40 text-xs font-semibold transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                              <span>
                                {editingRole.userCount > 0
                                  ? `Đang có ${editingRole.userCount} user (không thể xóa)`
                                  : "Xóa Role"}
                              </span>
                            </button>
                          )}
                        </div>
                      </>
                    );
                  })()}
                </form>
              </div>
            </section>
          )}

          {/* SECTION 3: Features & Visibility Matrix
              Luôn mount (chỉ ẩn khi xem mục khác) để nháp chưa lưu không bị xoá
              khi người dùng ghé qua mục khác rồi quay lại. */}
          <div className={activeSection === "features" ? undefined : "hidden"}>
            <AdminFeatureMatrix
              roles={roles}
              currentUser={currentUser}
              isSaving={savingRole}
              onSaveRoles={handleSaveRoleMatrix}
              onOpenCreateRole={openCreateRoleForm}
              onSelectRoleDetail={handleSelectRoleFromSidebar}
            />
          </div>

          {/* SECTION 4: AI Providers API Key Configuration */}
          {activeSection === "ai-keys" && (
            <section className="space-y-4">
              <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-5 shadow-sm flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <div>
                  <h2 className="text-base sm:text-lg font-bold text-slate-900 dark:text-white">
                    Quản lý API Key cho các mô hình AI
                  </h2>
                  <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                    Dán khóa mới trực tiếp trên web để dùng ngay cho Chatbox AI và Phân tích video mà không cần sửa code hay tệp{" "}
                    <code className="font-mono bg-slate-100 dark:bg-white/10 px-1 py-0.5 rounded">
                      .env
                    </code>
                    . Khóa được mã hóa AES-256-GCM trước khi lưu cơ sở dữ liệu.
                  </p>
                </div>
                {!canPersistToDb && (
                  <div className="px-3 py-1.5 rounded-xl bg-amber-50 dark:bg-amber-950/60 border border-amber-200 dark:border-amber-800 text-xs font-medium text-amber-800 dark:text-amber-200 shrink-0">
                    Thiếu AUTOCUT_MASTER_KEY trên server production
                  </div>
                )}
              </div>

              {loadingKeys && providers.length === 0 ? (
                <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl py-12 text-center text-slate-500">
                  <Loader2 className="w-5 h-5 animate-spin inline-block mr-2 text-indigo-600" />
                  Đang tải cấu hình AI...
                </div>
              ) : (
                <div className="grid grid-cols-1 xl:grid-cols-2 gap-4">
                  {providers.map((item) => {
                    const isBusy = busyProvider === item.provider;
                    const draft = keyDrafts[item.provider] || "";
                    const modelVal = modelDrafts[item.provider] ?? item.defaultModel ?? "";
                    const isRevealed = Boolean(revealedDrafts[item.provider]);
                    const testResult = providerTestFeedback[item.provider];

                    return (
                      <article
                        key={item.provider}
                        className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-5 shadow-sm flex flex-col justify-between gap-4"
                      >
                        <div className="space-y-3">
                          <div className="flex items-start justify-between gap-3">
                            <div>
                              <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                                {item.displayName}
                              </h3>
                              <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                                {PROVIDER_SCOPE_NOTE[item.provider] ||
                                  "Cấu hình API nhà cung cấp AI"}
                              </p>
                            </div>

                            <span
                              className={`px-2.5 py-0.5 rounded-full text-[11px] font-semibold shrink-0 border ${
                                item.source === "DATABASE"
                                  ? "bg-emerald-50 dark:bg-emerald-950/50 text-emerald-700 dark:text-emerald-300 border-emerald-200 dark:border-emerald-800"
                                  : item.source === "ENV"
                                  ? "bg-amber-50 dark:bg-amber-950/50 text-amber-700 dark:text-amber-300 border-amber-200 dark:border-amber-800"
                                  : "bg-slate-100 dark:bg-white/10 text-slate-600 dark:text-slate-400 border-slate-200 dark:border-white/10"
                              }`}
                            >
                              {item.source === "DATABASE"
                                ? "Đang dùng Key Web (DB)"
                                : item.source === "ENV"
                                ? "Đang dùng .env"
                                : "Chưa có Key"}
                            </span>
                          </div>

                          {/* Current Masked Key Status */}
                          <div className="flex flex-wrap items-center justify-between gap-2 px-3 py-2 rounded-xl bg-slate-50 dark:bg-white/5 border border-slate-200/80 dark:border-white/10 text-xs">
                            <span className="text-slate-500 dark:text-slate-400">
                              Khóa hiện tại:{" "}
                              <span className="font-mono font-semibold text-slate-800 dark:text-slate-100">
                                {item.keyHint || "Chưa thiết lập"}
                              </span>
                            </span>
                            {item.lastTestOk !== null && item.lastTestOk !== undefined && (
                              <span
                                className={`font-semibold ${
                                  item.lastTestOk ? "text-emerald-600" : "text-rose-600"
                                }`}
                              >
                                {item.lastTestOk ? "Kiểm tra: OK" : "Kiểm tra: Lỗi"}
                              </span>
                            )}
                          </div>

                          {/* Paste API Key Input */}
                          <div className="space-y-2.5">
                            <div>
                              <label
                                htmlFor={`key-input-${item.provider}`}
                                className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1"
                              >
                                Dán API Key mới ({item.provider.toUpperCase()})
                              </label>
                              <div className="relative">
                                <input
                                  id={`key-input-${item.provider}`}
                                  type={isRevealed ? "text" : "password"}
                                  autoComplete="off"
                                  value={draft}
                                  onChange={(e) =>
                                    setKeyDrafts((prev) => ({
                                      ...prev,
                                      [item.provider]: e.target.value,
                                    }))
                                  }
                                  placeholder="Dán API key mới vào đây..."
                                  className="w-full pr-10 pl-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-slate-950 text-xs font-mono text-slate-800 dark:text-slate-100 placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                                />
                                <button
                                  type="button"
                                  onClick={() =>
                                    setRevealedDrafts((prev) => ({
                                      ...prev,
                                      [item.provider]: !prev[item.provider],
                                    }))
                                  }
                                  className="absolute right-2.5 top-1/2 -translate-y-1/2 text-slate-400 hover:text-slate-700 dark:hover:text-slate-200 p-1 cursor-pointer"
                                  title={isRevealed ? "Ẩn khóa đang nhập" : "Hiện khóa đang nhập"}
                                >
                                  {isRevealed ? (
                                    <EyeOff className="w-3.5 h-3.5" />
                                  ) : (
                                    <Eye className="w-3.5 h-3.5" />
                                  )}
                                </button>
                              </div>
                            </div>

                            <div>
                              <label
                                htmlFor={`model-input-${item.provider}`}
                                className="block text-xs font-semibold text-slate-700 dark:text-slate-300 mb-1"
                              >
                                Model mặc định (tùy chọn)
                              </label>
                              <input
                                id={`model-input-${item.provider}`}
                                type="text"
                                value={modelVal}
                                onChange={(e) =>
                                  setModelDrafts((prev) => ({
                                    ...prev,
                                    [item.provider]: e.target.value,
                                  }))
                                }
                                className="w-full px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-xs font-mono text-slate-700 dark:text-slate-200 focus:outline-none focus:ring-2 focus:ring-indigo-500"
                              />
                            </div>
                          </div>

                          {/* Inline Test Result */}
                          {testResult && (
                            <div
                              className={`px-3 py-2 rounded-xl text-xs font-medium border ${
                                testResult.ok
                                  ? "bg-emerald-50 dark:bg-emerald-950/40 border-emerald-200 dark:border-emerald-800 text-emerald-800 dark:text-emerald-200"
                                  : "bg-rose-50 dark:bg-rose-950/40 border-rose-200 dark:border-rose-800 text-rose-800 dark:text-rose-200"
                              }`}
                            >
                              {testResult.message}
                            </div>
                          )}
                        </div>

                        {/* Actions */}
                        <div className="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-slate-100 dark:border-white/10">
                          <div className="flex items-center gap-2">
                            <button
                              type="button"
                              disabled={isBusy || !draft.trim()}
                              onClick={() => handleSaveKey(item.provider)}
                              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-sm transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                            >
                              {isBusy ? (
                                <Loader2 className="w-3.5 h-3.5 animate-spin" />
                              ) : (
                                <Save className="w-3.5 h-3.5" />
                              )}
                              <span>Lưu Key</span>
                            </button>

                            <button
                              type="button"
                              disabled={isBusy || (!draft.trim() && !item.configured)}
                              onClick={() => handleTestKey(item.provider)}
                              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 text-slate-700 dark:text-slate-200 text-xs font-semibold transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
                            >
                              <FlaskConical className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
                              <span>Kiểm tra</span>
                            </button>
                          </div>

                          {item.source === "DATABASE" && (
                            <button
                              type="button"
                              disabled={isBusy}
                              onClick={() => handleDeleteKey(item.provider, item.displayName)}
                              className="inline-flex items-center gap-1 px-2.5 py-1.5 rounded-xl text-rose-600 hover:bg-rose-50 dark:hover:bg-rose-950/40 text-xs font-semibold transition cursor-pointer disabled:opacity-50"
                            >
                              <Trash2 className="w-3.5 h-3.5" />
                              <span>Gỡ khỏi Web</span>
                            </button>
                          )}
                        </div>
                      </article>
                    );
                  })}
                </div>
              )}
            </section>
          )}
        </main>
      </div>

      <AdminFooter
        activeSection={activeSection}
        onSelectSection={setActiveSection}
        canPersistToDb={canPersistToDb}
        currentRoleLabel={currentUser.roleName || currentUser.role}
      />
    </div>
  );
}
