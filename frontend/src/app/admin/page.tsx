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
  VISIBILITY_CATALOG,
  normalizeRoleCode,
  togglePermissionKey,
} from "@/lib/permissions";
import {
  ArrowLeft,
  CheckCircle2,
  AlertCircle,
  KeyRound,
  Loader2,
  Plus,
  RefreshCw,
  Scissors,
  Search,
  Shield,
  ShieldCheck,
  SlidersHorizontal,
  Trash2,
  Users,
  Eye,
  EyeOff,
  FlaskConical,
  Save,
  Lock,
  LayoutGrid,
} from "lucide-react";

type AdminTab = "users" | "ai-keys";
type UsersSubView = "list" | "roles";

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
  const [activeTab, setActiveTab] = useState<AdminTab>("users");

  // Users & Roles state
  const [usersSubView, setUsersSubView] = useState<UsersSubView>("list");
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

  // Global notice
  const [notice, setNotice] = useState<{ type: "success" | "error"; message: string } | null>(null);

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
    setUsersSubView("roles");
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

  const filteredUsers = useMemo(
    () => filterAdminUsers(users, userSearch, roleFilter),
    [users, userSearch, roleFilter]
  );

  const configuredProvidersCount = useMemo(
    () => providers.filter((p) => p.configured).length,
    [providers]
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

  return (
    <div className="min-h-screen bg-[#f4f6f8] dark:bg-slate-950 text-slate-800 dark:text-slate-100 flex flex-col">
      {/* Header bar */}
      <header className="h-14 bg-white/90 dark:bg-slate-900/90 backdrop-blur-md border-b border-slate-200 dark:border-white/10 px-4 sm:px-8 flex items-center justify-between sticky top-0 z-30">
        <div className="flex items-center gap-3">
          <button
            type="button"
            onClick={() => router.push("/")}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 dark:hover:bg-white/10 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer"
          >
            <ArrowLeft className="w-3.5 h-3.5" />
            <span>Studio</span>
          </button>

          <div className="flex items-center gap-2">
            <div className="w-7 h-7 rounded-lg bg-indigo-600 flex items-center justify-center text-white">
              <Scissors className="w-3.5 h-3.5" />
            </div>
            <h1 className="text-sm sm:text-base font-bold text-slate-900 dark:text-white tracking-tight">
              Bảng Quản Trị AutoCut
            </h1>
          </div>
        </div>

        <div className="flex items-center gap-2.5">
          <button
            type="button"
            onClick={loadAllAdminData}
            disabled={loadingUsers || loadingKeys}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer disabled:opacity-50"
          >
            <RefreshCw className={`w-3.5 h-3.5 ${loadingUsers || loadingKeys ? "animate-spin" : ""}`} />
            <span>Làm mới</span>
          </button>

          <div className="hidden sm:flex items-center gap-2 px-3 py-1 rounded-full bg-indigo-50 dark:bg-indigo-950/60 border border-indigo-200 dark:border-indigo-800 text-xs font-semibold text-indigo-700 dark:text-indigo-300">
            <ShieldCheck className="w-3.5 h-3.5" />
            <span>{currentUser.email}</span>
          </div>
        </div>
      </header>

      <main className="flex-1 max-w-6xl w-full mx-auto px-4 sm:px-8 py-6 space-y-5">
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
              className="text-xs font-semibold opacity-70 hover:opacity-100 px-2 py-0.5 rounded cursor-pointer"
            >
              Đóng
            </button>
          </div>
        )}

        {/* Section Navigation Tabs */}
        <div className="flex flex-wrap items-center gap-2 border-b border-slate-200 dark:border-white/10 pb-3">
          <button
            type="button"
            onClick={() => setActiveTab("users")}
            className={`inline-flex items-center gap-2 px-4 py-2 rounded-xl text-sm font-semibold transition cursor-pointer ${
              activeTab === "users"
                ? "bg-indigo-600 text-white shadow-xs"
                : "bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 text-slate-700 dark:text-slate-300 hover:bg-slate-50"
            }`}
          >
            <Users className="w-4 h-4" />
            <span>Quản lý người dùng &amp; Role</span>
            <span
              className={`px-2 py-0.5 rounded-full text-xs font-mono tabular-nums ${
                activeTab === "users"
                  ? "bg-white/20 text-white"
                  : "bg-slate-100 dark:bg-white/10 text-slate-600 dark:text-slate-300"
              }`}
            >
              {users.length}
            </span>
          </button>

          <button
            type="button"
            onClick={() => setActiveTab("ai-keys")}
            className={`inline-flex items-center gap-2 px-4 py-2 rounded-xl text-sm font-semibold transition cursor-pointer ${
              activeTab === "ai-keys"
                ? "bg-indigo-600 text-white shadow-xs"
                : "bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 text-slate-700 dark:text-slate-300 hover:bg-slate-50"
            }`}
          >
            <KeyRound className="w-4 h-4" />
            <span>Cấu hình API Key AI</span>
            <span
              className={`px-2 py-0.5 rounded-full text-xs font-mono tabular-nums ${
                activeTab === "ai-keys"
                  ? "bg-white/20 text-white"
                  : "bg-emerald-50 dark:bg-emerald-950/60 text-emerald-700 dark:text-emerald-300"
              }`}
            >
              {configuredProvidersCount}/{providers.length || 4}
            </span>
          </button>
        </div>

        {/* TAB 1: User Management + Custom Role & Permissions Screen */}
        {activeTab === "users" && (
          <section className="space-y-4">
            {/* Sub-view Bar inside User Management */}
            <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl p-4 flex flex-col md:flex-row md:items-center justify-between gap-3">
              <div>
                <h2 className="text-base font-bold text-slate-900 dark:text-white">
                  Quản lý người dùng &amp; Phân quyền Role
                </h2>
                <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                  Gán vai trò cho từng tài khoản hoặc tạo Role mới với bảng tích chọn màn hình hiển thị và tính năng được phép dùng.
                </p>
              </div>

              <div className="flex flex-wrap items-center gap-2">
                <div className="inline-flex rounded-xl bg-slate-100 dark:bg-white/5 p-1 border border-slate-200/80 dark:border-white/10">
                  <button
                    type="button"
                    onClick={() => setUsersSubView("list")}
                    className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition cursor-pointer ${
                      usersSubView === "list"
                        ? "bg-white dark:bg-slate-800 text-slate-900 dark:text-white shadow-2xs"
                        : "text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white"
                    }`}
                  >
                    <Users className="w-3.5 h-3.5" />
                    <span>Danh sách tài khoản</span>
                    <span className="px-1.5 py-0.2 rounded-full bg-slate-100 dark:bg-white/10 text-[11px] font-mono tabular-nums">
                      {users.length}
                    </span>
                  </button>

                  <button
                    type="button"
                    onClick={() => setUsersSubView("roles")}
                    className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition cursor-pointer ${
                      usersSubView === "roles"
                        ? "bg-white dark:bg-slate-800 text-indigo-700 dark:text-indigo-300 shadow-2xs"
                        : "text-slate-600 dark:text-slate-400 hover:text-slate-900 dark:hover:text-white"
                    }`}
                  >
                    <SlidersHorizontal className="w-3.5 h-3.5" />
                    <span>Quản lý Role &amp; Quyền</span>
                    <span className="px-1.5 py-0.2 rounded-full bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 text-[11px] font-mono tabular-nums">
                      {roles.length || ADMIN_ROLE_OPTIONS.length}
                    </span>
                  </button>
                </div>

                <button
                  type="button"
                  onClick={openCreateRoleForm}
                  className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-xs transition cursor-pointer"
                >
                  <Plus className="w-3.5 h-3.5" />
                  <span>Tạo Role mới</span>
                </button>
              </div>
            </div>

            {usersSubView === "list" && (
              <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl shadow-xs overflow-hidden">
                <div className="p-4 sm:px-5 border-b border-slate-200 dark:border-white/10 flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                  <div className="text-xs font-medium text-slate-600 dark:text-slate-400">
                    Đổi trực tiếp Role của từng user ngay trên bảng. Hệ thống bảo vệ không cho hạ quyền Admin cuối cùng.
                  </div>

                  <div className="flex flex-wrap items-center gap-2">
                    <div className="relative">
                      <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
                      <input
                        type="text"
                        value={userSearch}
                        onChange={(e) => setUserSearch(e.target.value)}
                        placeholder="Tìm email hoặc họ tên..."
                        className="pl-9 pr-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-sm text-slate-800 dark:text-slate-100 placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-indigo-500 w-56"
                      />
                    </div>

                    <select
                      aria-label="Lọc theo vai trò"
                      value={roleFilter}
                      onChange={(e) => setRoleFilter(e.target.value)}
                      className="px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-sm font-medium text-slate-700 dark:text-slate-200 focus:outline-none focus:ring-2 focus:ring-indigo-500"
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
                        <th className="py-3 px-5">Người dùng</th>
                        <th className="py-3 px-4">Vai trò (Role)</th>
                        <th className="py-3 px-4">Trạng thái</th>
                        <th className="py-3 px-4">Dung lượng</th>
                        <th className="py-3 px-5">Đăng nhập gần nhất</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100 dark:divide-white/5 text-sm">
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
                          const initial = (u.full_name || u.email || "U").trim().charAt(0).toUpperCase();
                          const assignableRoles =
                            roles.length > 0
                              ? roles.map((r) => ({ value: r.code, label: `${r.name}` }))
                              : ADMIN_ROLE_OPTIONS.map((o) => ({ value: o.value, label: o.label }));
                          const roleExistsInList = assignableRoles.some(
                            (r) => r.value.toUpperCase() === (u.role || "").toUpperCase()
                          );

                          return (
                            <tr
                              key={uid}
                              className="hover:bg-slate-50/70 dark:hover:bg-white/[0.02] transition-colors"
                            >
                              <td className="py-3.5 px-5">
                                <div className="flex items-center gap-3">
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
                                        <span className="text-[10px] font-bold px-1.5 py-0.5 rounded bg-indigo-100 dark:bg-indigo-900/60 text-indigo-700 dark:text-indigo-300">
                                          Bạn
                                        </span>
                                      )}
                                    </div>
                                    <div className="text-xs text-slate-500 dark:text-slate-400 font-mono truncate">
                                      {u.email}
                                    </div>
                                  </div>
                                </div>
                              </td>

                              <td className="py-3.5 px-4">
                                <div className="flex items-center gap-2">
                                  <select
                                    aria-label={`Vai trò của ${u.email}`}
                                    value={u.role}
                                    disabled={isBusy}
                                    onChange={(e) => handleRoleChange(u, e.target.value as SystemRole)}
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
                                  {isBusy && <Loader2 className="w-3.5 h-3.5 animate-spin text-indigo-600" />}
                                </div>
                              </td>

                              <td className="py-3.5 px-4">
                                <span
                                  className={`inline-flex items-center px-2.5 py-0.5 rounded-full text-xs font-semibold ${
                                    u.is_active !== false
                                      ? "bg-emerald-50 dark:bg-emerald-950/50 text-emerald-700 dark:text-emerald-300 border border-emerald-200/80 dark:border-emerald-800"
                                      : "bg-rose-50 dark:bg-rose-950/50 text-rose-700 dark:text-rose-300 border border-rose-200/80 dark:border-rose-800"
                                  }`}
                                >
                                  {u.is_active !== false ? "Hoạt động" : "Tạm khóa"}
                                </span>
                              </td>

                              <td className="py-3.5 px-4 font-mono text-xs tabular-nums text-slate-600 dark:text-slate-300">
                                {formatBytesCompact(u.storage_used_bytes)} /{" "}
                                {formatBytesCompact(u.storage_limit_bytes)}
                              </td>

                              <td className="py-3.5 px-5 font-mono text-xs tabular-nums text-slate-500 dark:text-slate-400">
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
            )}

            {usersSubView === "roles" && (
              <div className="grid grid-cols-1 lg:grid-cols-12 gap-5 items-start">
                {/* Cột trái: Danh sách các Role hiện có */}
                <aside className="lg:col-span-4 bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl p-4 space-y-3">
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
                            Hiển thị: {role.visibility.length}/{VISIBILITY_CATALOG.length} · Tính năng:{" "}
                            {role.features.length}/{FEATURE_CATALOG.length}
                          </div>
                        </button>
                      );
                    })}
                  </div>
                </aside>

                {/* Cột phải: Màn tạo mới / tích chọn quyền hiển thị & tính năng */}
                <form
                  onSubmit={handleSaveRole}
                  className="lg:col-span-8 bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl p-5 space-y-6"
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

                        {/* Thông tin định danh Role */}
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

                        {/* Nhóm 1: Hiển thị giao diện */}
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
                                  onClick={() => setRoleVisibilityDraft([...ALL_VISIBILITY_KEYS])}
                                  className="text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer"
                                >
                                  Chọn tất cả
                                </button>
                                <button
                                  type="button"
                                  onClick={() => setRoleVisibilityDraft([])}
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
                              return (
                                <label
                                  key={item.key}
                                  className={`flex items-start gap-3 p-3 rounded-xl border transition select-none ${
                                    isLockedAdmin ? "cursor-not-allowed opacity-85" : "cursor-pointer"
                                  } ${
                                    checked
                                      ? "border-indigo-300 dark:border-indigo-700 bg-indigo-50/50 dark:bg-indigo-950/30"
                                      : "border-slate-200 dark:border-white/10 hover:bg-slate-50 dark:hover:bg-white/[0.02]"
                                  }`}
                                >
                                  <input
                                    type="checkbox"
                                    checked={checked}
                                    disabled={isLockedAdmin}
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

                        {/* Nhóm 2: Quyền sử dụng tính năng */}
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
                                  onClick={() => setRoleFeaturesDraft([...ALL_FEATURE_KEYS])}
                                  className="text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer"
                                >
                                  Chọn tất cả
                                </button>
                                <button
                                  type="button"
                                  onClick={() => setRoleFeaturesDraft([])}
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
                              return (
                                <label
                                  key={item.key}
                                  className={`flex items-start gap-3 p-3 rounded-xl border transition select-none ${
                                    isLockedAdmin ? "cursor-not-allowed opacity-85" : "cursor-pointer"
                                  } ${
                                    checked
                                      ? "border-emerald-300 dark:border-emerald-700 bg-emerald-50/45 dark:bg-emerald-950/25"
                                      : "border-slate-200 dark:border-white/10 hover:bg-slate-50 dark:hover:bg-white/[0.02]"
                                  }`}
                                >
                                  <input
                                    type="checkbox"
                                    checked={checked}
                                    disabled={isLockedAdmin}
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
                              className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-xs transition cursor-pointer disabled:opacity-50"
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
            )}
          </section>
        )}

        {/* TAB 2: AI Providers API Key Configuration */}
        {activeTab === "ai-keys" && (
          <section className="space-y-4">
            <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl p-5 shadow-xs flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <div>
                <h2 className="text-base font-bold text-slate-900 dark:text-white">
                  Quản lý API Key cho các mô hình AI
                </h2>
                <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                  Dán khóa mới trực tiếp trên web để dùng ngay cho Chatbox AI và Phân tích video mà không cần sửa code hay tệp{" "}
                  <code className="font-mono bg-slate-100 dark:bg-white/10 px-1 py-0.5 rounded">.env</code>. Khóa được mã hóa AES-256-GCM trước khi lưu cơ sở dữ liệu.
                </p>
              </div>
              {!canPersistToDb && (
                <div className="px-3 py-1.5 rounded-xl bg-amber-50 dark:bg-amber-950/60 border border-amber-200 dark:border-amber-800 text-xs font-medium text-amber-800 dark:text-amber-200 shrink-0">
                  Thiếu AUTOCUT_MASTER_KEY trên server production
                </div>
              )}
            </div>

            {loadingKeys && providers.length === 0 ? (
              <div className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl py-12 text-center text-slate-500">
                <Loader2 className="w-5 h-5 animate-spin inline-block mr-2 text-indigo-600" />
                Đang tải cấu hình AI...
              </div>
            ) : (
              <div className="grid grid-cols-1 lg:grid-cols-2 gap-4">
                {providers.map((item) => {
                  const isBusy = busyProvider === item.provider;
                  const draft = keyDrafts[item.provider] || "";
                  const modelVal = modelDrafts[item.provider] ?? item.defaultModel ?? "";
                  const isRevealed = Boolean(revealedDrafts[item.provider]);
                  const testResult = providerTestFeedback[item.provider];

                  return (
                    <article
                      key={item.provider}
                      className="bg-white dark:bg-slate-900 border border-slate-200 dark:border-white/10 rounded-2xl p-5 shadow-xs flex flex-col justify-between gap-4"
                    >
                      <div className="space-y-3">
                        <div className="flex items-start justify-between gap-3">
                          <div>
                            <h3 className="text-sm font-bold text-slate-900 dark:text-white">
                              {item.displayName}
                            </h3>
                            <p className="text-xs text-slate-500 dark:text-slate-400 mt-0.5">
                              {PROVIDER_SCOPE_NOTE[item.provider] || "Cấu hình API nhà cung cấp AI"}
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
                            className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-2xs transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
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
  );
}
