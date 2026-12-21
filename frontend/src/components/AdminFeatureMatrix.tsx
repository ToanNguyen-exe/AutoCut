"use client";

import React, { useEffect, useMemo, useState } from "react";
import { User } from "@/types";
import { AdminRoleItem } from "@/lib/admin";
import {
  FEATURE_CATALOG,
  RoleFeatureKey,
  RoleVisibilityKey,
  VISIBILITY_CATALOG,
  arePermissionSetsEqual,
  hasFeaturePermission,
  hasVisibilityPermission,
  togglePermissionKey,
} from "@/lib/permissions";
import {
  LayoutGrid,
  Loader2,
  Lock,
  Plus,
  RotateCcw,
  Save,
  Search,
  SlidersHorizontal,
} from "lucide-react";

export interface RoleMatrixUpdateItem {
  code: string;
  name: string;
  description: string;
  visibility: RoleVisibilityKey[];
  features: RoleFeatureKey[];
}

interface AdminFeatureMatrixProps {
  roles: AdminRoleItem[];
  currentUser: User;
  isSaving: boolean;
  onSaveRoles: (updates: RoleMatrixUpdateItem[]) => Promise<boolean>;
  onOpenCreateRole: () => void;
  onSelectRoleDetail: (role: AdminRoleItem) => void;
}

type PermissionDraftMap = Record<
  string,
  { visibility: RoleVisibilityKey[]; features: RoleFeatureKey[] }
>;

export const AdminFeatureMatrix: React.FC<AdminFeatureMatrixProps> = ({
  roles,
  currentUser,
  isSaving,
  onSaveRoles,
  onOpenCreateRole,
  onSelectRoleDetail,
}) => {
  const [searchQuery, setSearchQuery] = useState("");
  const [categoryFilter, setCategoryFilter] = useState<"all" | "visibility" | "feature">("all");
  const [drafts, setDrafts] = useState<PermissionDraftMap>({});

  useEffect(() => {
    const next: PermissionDraftMap = {};
    for (const role of roles) {
      next[role.code] = {
        visibility: [...role.visibility],
        features: [...role.features],
      };
    }
    setDrafts(next);
  }, [roles]);

  const isSystemAdminCaller = (currentUser.role || "").trim().toUpperCase() === "ADMIN";
  const totalCatalogCount = VISIBILITY_CATALOG.length + FEATURE_CATALOG.length;

  const dirtyRoles = useMemo(() => {
    return roles.filter((role) => {
      if (role.code.toUpperCase() === "ADMIN") return false;
      const draft = drafts[role.code];
      if (!draft) return false;
      return (
        !arePermissionSetsEqual(draft.visibility, role.visibility) ||
        !arePermissionSetsEqual(draft.features, role.features)
      );
    });
  }, [roles, drafts]);

  const dirtyCodeSet = useMemo(() => new Set(dirtyRoles.map((r) => r.code)), [dirtyRoles]);

  const needle = searchQuery.trim().toLowerCase();
  const filteredVisibility = useMemo(() => {
    if (categoryFilter === "feature") return [];
    if (!needle) return VISIBILITY_CATALOG;
    return VISIBILITY_CATALOG.filter(
      (item) =>
        item.label.toLowerCase().includes(needle) ||
        item.description.toLowerCase().includes(needle) ||
        item.key.toLowerCase().includes(needle)
    );
  }, [categoryFilter, needle]);

  const filteredFeatures = useMemo(() => {
    if (categoryFilter === "visibility") return [];
    if (!needle) return FEATURE_CATALOG;
    return FEATURE_CATALOG.filter(
      (item) =>
        item.label.toLowerCase().includes(needle) ||
        item.description.toLowerCase().includes(needle) ||
        item.key.toLowerCase().includes(needle)
    );
  }, [categoryFilter, needle]);

  const handleToggleCell = (
    roleCode: string,
    category: "visibility" | "feature",
    key: RoleVisibilityKey | RoleFeatureKey
  ) => {
    if (roleCode.toUpperCase() === "ADMIN") return;
    setDrafts((prev) => {
      const current = prev[roleCode];
      if (!current) return prev;
      if (category === "visibility") {
        return {
          ...prev,
          [roleCode]: {
            ...current,
            visibility: togglePermissionKey(current.visibility, key as RoleVisibilityKey),
          },
        };
      }
      return {
        ...prev,
        [roleCode]: {
          ...current,
          features: togglePermissionKey(current.features, key as RoleFeatureKey),
        },
      };
    });
  };

  const handleResetAll = () => {
    const resetMap: PermissionDraftMap = {};
    for (const role of roles) {
      resetMap[role.code] = {
        visibility: [...role.visibility],
        features: [...role.features],
      };
    }
    setDrafts(resetMap);
  };

  const buildUpdatePayload = (targetRoles: AdminRoleItem[]): RoleMatrixUpdateItem[] =>
    targetRoles.map((role) => {
      const draft = drafts[role.code] || {
        visibility: [...role.visibility],
        features: [...role.features],
      };
      return {
        code: role.code,
        name: role.name,
        description: role.description || "",
        visibility: [...draft.visibility],
        features: [...draft.features],
      };
    });

  return (
    <section className="space-y-4">
      {/* Header & Global Controls */}
      <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-4 sm:p-5 shadow-sm flex flex-col xl:flex-row xl:items-center justify-between gap-4">
        <div className="space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <h2 className="text-base sm:text-lg font-bold text-slate-900 dark:text-white">
              Quản lý Tính năng
            </h2>
            {dirtyRoles.length > 0 && (
              <span className="px-2.5 py-0.5 rounded-full text-xs font-semibold bg-amber-50 dark:bg-amber-950/60 text-amber-700 dark:text-amber-300 border border-amber-200 dark:border-amber-800 tabular-nums">
                {dirtyRoles.length} Role có thay đổi chưa lưu
              </span>
            )}
          </div>
          <p className="text-xs text-slate-500 dark:text-slate-400">
            Xem tổng thể và bật/tắt nhanh từng màn hình hiển thị ({VISIBILITY_CATALOG.length}) và tính năng thao tác ({FEATURE_CATALOG.length}) cho từng vai trò.
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-2 shrink-0">
          <button
            type="button"
            onClick={onOpenCreateRole}
            className="inline-flex items-center gap-1.5 px-3.5 py-2 rounded-xl border border-indigo-200 dark:border-indigo-700 bg-indigo-50/80 dark:bg-indigo-950/50 hover:bg-indigo-100 text-indigo-700 dark:text-indigo-300 text-xs font-semibold transition cursor-pointer"
          >
            <Plus className="w-3.5 h-3.5" />
            <span>Thêm Role mới</span>
          </button>

          <button
            type="button"
            disabled={isSaving || dirtyRoles.length === 0}
            onClick={handleResetAll}
            className="inline-flex items-center gap-1.5 px-3 py-2 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 text-slate-700 dark:text-slate-200 text-xs font-semibold transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            <span>Hoàn tác</span>
          </button>

          <button
            type="button"
            disabled={isSaving || dirtyRoles.length === 0}
            onClick={() => onSaveRoles(buildUpdatePayload(dirtyRoles))}
            className="inline-flex items-center gap-1.5 px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-sm transition cursor-pointer disabled:opacity-45 disabled:cursor-not-allowed"
          >
            {isSaving ? (
              <Loader2 className="w-3.5 h-3.5 animate-spin" />
            ) : (
              <Save className="w-3.5 h-3.5" />
            )}
            <span>
              Lưu{dirtyRoles.length > 0 ? ` (${dirtyRoles.length})` : ""}
            </span>
          </button>
        </div>
      </div>

      {/* Filter Strip */}
      <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl p-3.5 shadow-sm flex flex-col sm:flex-row sm:items-center justify-between gap-3">
        <div className="flex flex-wrap items-center gap-1.5">
          {[
            { id: "all" as const, label: `Tất cả (${totalCatalogCount})` },
            { id: "visibility" as const, label: `Hiển thị giao diện (${VISIBILITY_CATALOG.length})` },
            { id: "feature" as const, label: `Tính năng thao tác (${FEATURE_CATALOG.length})` },
          ].map((tab) => (
            <button
              key={tab.id}
              type="button"
              onClick={() => setCategoryFilter(tab.id)}
              className={`px-3 py-1.5 rounded-xl text-xs font-semibold border transition cursor-pointer ${
                categoryFilter === tab.id
                  ? "bg-slate-900 dark:bg-indigo-600 text-white border-slate-900 dark:border-indigo-600"
                  : "bg-slate-50 dark:bg-white/5 text-slate-600 dark:text-slate-300 border-slate-200/80 dark:border-white/10 hover:bg-slate-100"
              }`}
            >
              {tab.label}
            </button>
          ))}
        </div>

        <div className="relative">
          <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Tìm tên tính năng hoặc màn hình..."
            className="pl-9 pr-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-slate-50 dark:bg-white/5 text-xs text-slate-800 dark:text-slate-100 placeholder:text-slate-400 focus:outline-none focus:ring-2 focus:ring-indigo-500 w-full sm:w-64"
          />
        </div>
      </div>

      {/* Matrix Table */}
      <div className="bg-white dark:bg-slate-900 border border-slate-200/80 dark:border-white/10 rounded-2xl shadow-sm overflow-hidden">
        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse min-w-[720px]">
            <thead>
              <tr className="bg-slate-50/90 dark:bg-slate-800/70 border-b border-slate-200 dark:border-white/10">
                <th className="sticky left-0 z-20 bg-slate-50/95 dark:bg-slate-800/95 backdrop-blur-sm py-3.5 px-4 sm:px-5 min-w-[270px] border-r border-slate-200/80 dark:border-white/10">
                  <div className="text-xs font-bold text-slate-800 dark:text-slate-100 uppercase tracking-wider">
                    Quyền / Tính năng
                  </div>
                  <div className="text-[11px] font-normal text-slate-500 dark:text-slate-400 mt-0.5">
                    Tổng cộng {totalCatalogCount} mục kiểm soát
                  </div>
                </th>

                {roles.map((role) => {
                  const isLockedAdmin = role.code.toUpperCase() === "ADMIN";
                  const isDirty = dirtyCodeSet.has(role.code);
                  const draft = drafts[role.code];
                  const activeCount = draft
                    ? draft.visibility.length + draft.features.length
                    : role.visibility.length + role.features.length;

                  return (
                    <th
                      key={role.code}
                      className={`py-3 px-3 text-center min-w-[140px] border-r last:border-r-0 border-slate-200/60 dark:border-white/10 align-top ${
                        isDirty ? "bg-amber-50/60 dark:bg-amber-950/20" : ""
                      }`}
                    >
                      <div className="flex flex-col items-center gap-1">
                        <div className="flex items-center justify-center gap-1 max-w-[150px]">
                          {isLockedAdmin && (
                            <Lock className="w-3 h-3 text-indigo-600 dark:text-indigo-400 shrink-0" />
                          )}
                          <span className="text-xs font-bold text-slate-900 dark:text-white truncate">
                            {role.name}
                          </span>
                        </div>
                        <span className="text-[11px] font-mono text-slate-500 dark:text-slate-400">
                          {role.code} · {activeCount}/{totalCatalogCount}
                        </span>
                        <div className="flex items-center gap-1.5 mt-0.5">
                          <button
                            type="button"
                            onClick={() => onSelectRoleDetail(role)}
                            className="text-[11px] font-semibold text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer"
                          >
                            Chi tiết
                          </button>
                          {isDirty && (
                            <button
                              type="button"
                              disabled={isSaving}
                              onClick={() => onSaveRoles(buildUpdatePayload([role]))}
                              className="px-2 py-0.5 rounded-md bg-indigo-600 hover:bg-indigo-700 text-white text-[11px] font-semibold cursor-pointer disabled:opacity-50"
                            >
                              Lưu
                            </button>
                          )}
                        </div>
                      </div>
                    </th>
                  );
                })}
              </tr>
            </thead>

            <tbody className="divide-y divide-slate-100 dark:divide-white/5 text-xs">
              {filteredVisibility.length === 0 && filteredFeatures.length === 0 && (
                <tr>
                  <td colSpan={roles.length + 1} className="py-10 text-center text-slate-500">
                    Không tìm thấy màn hình hoặc tính năng nào khớp từ khóa &ldquo;{searchQuery}&rdquo;.
                  </td>
                </tr>
              )}

              {filteredVisibility.length > 0 && (
                <>
                  <tr className="bg-indigo-50/60 dark:bg-indigo-950/30">
                    <td
                      colSpan={roles.length + 1}
                      className="py-2.5 px-4 sm:px-5 font-bold text-indigo-800 dark:text-indigo-200"
                    >
                      <div className="flex items-center gap-2">
                        <LayoutGrid className="w-4 h-4 shrink-0" />
                        <span>Nhóm 1: Quyền hiển thị giao diện ({filteredVisibility.length})</span>
                      </div>
                    </td>
                  </tr>

                  {filteredVisibility.map((item) => {
                    const callerCanGrant =
                      isSystemAdminCaller || hasVisibilityPermission(currentUser, item.key);
                    return (
                      <tr
                        key={item.key}
                        className="hover:bg-slate-50/70 dark:hover:bg-white/[0.02] transition-colors"
                      >
                        <td className="sticky left-0 z-10 bg-white dark:bg-slate-900 py-3 px-4 sm:px-5 border-r border-slate-200/70 dark:border-white/10">
                          <div className="font-semibold text-slate-900 dark:text-white">
                            {item.label}
                          </div>
                          <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                            {item.description}
                          </div>
                        </td>

                        {roles.map((role) => {
                          const isLockedAdmin = role.code.toUpperCase() === "ADMIN";
                          const checked = isLockedAdmin
                            ? true
                            : Boolean(drafts[role.code]?.visibility.includes(item.key));
                          const wasGrantedInRole = role.visibility.includes(item.key);
                          const disabled =
                            isLockedAdmin || isSaving || (!callerCanGrant && !wasGrantedInRole);
                          return (
                            <td
                              key={`${role.code}-${item.key}`}
                              className="py-3 px-3 text-center border-r last:border-r-0 border-slate-100 dark:border-white/5"
                            >
                              <input
                                type="checkbox"
                                aria-label={`${item.label} cho vai trò ${role.name}`}
                                checked={checked}
                                disabled={disabled}
                                title={
                                  isLockedAdmin
                                    ? "ADMIN luôn giữ toàn quyền hệ thống"
                                    : !callerCanGrant
                                    ? "Bạn không thể cấp quyền mà tài khoản của bạn chưa có"
                                    : undefined
                                }
                                onChange={() =>
                                  handleToggleCell(role.code, "visibility", item.key)
                                }
                                className="h-4 w-4 rounded border-slate-300 text-indigo-600 focus:ring-indigo-500 cursor-pointer disabled:cursor-not-allowed disabled:opacity-60"
                              />
                            </td>
                          );
                        })}
                      </tr>
                    );
                  })}
                </>
              )}

              {filteredFeatures.length > 0 && (
                <>
                  <tr className="bg-emerald-50/60 dark:bg-emerald-950/30">
                    <td
                      colSpan={roles.length + 1}
                      className="py-2.5 px-4 sm:px-5 font-bold text-emerald-800 dark:text-emerald-200"
                    >
                      <div className="flex items-center gap-2">
                        <SlidersHorizontal className="w-4 h-4 shrink-0" />
                        <span>Nhóm 2: Quyền sử dụng tính năng ({filteredFeatures.length})</span>
                      </div>
                    </td>
                  </tr>

                  {filteredFeatures.map((item) => {
                    const callerCanGrant =
                      isSystemAdminCaller || hasFeaturePermission(currentUser, item.key);
                    return (
                      <tr
                        key={item.key}
                        className="hover:bg-slate-50/70 dark:hover:bg-white/[0.02] transition-colors"
                      >
                        <td className="sticky left-0 z-10 bg-white dark:bg-slate-900 py-3 px-4 sm:px-5 border-r border-slate-200/70 dark:border-white/10">
                          <div className="font-semibold text-slate-900 dark:text-white">
                            {item.label}
                          </div>
                          <div className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
                            {item.description}
                          </div>
                        </td>

                        {roles.map((role) => {
                          const isLockedAdmin = role.code.toUpperCase() === "ADMIN";
                          const checked = isLockedAdmin
                            ? true
                            : Boolean(drafts[role.code]?.features.includes(item.key));
                          const wasGrantedInRole = role.features.includes(item.key);
                          const disabled =
                            isLockedAdmin || isSaving || (!callerCanGrant && !wasGrantedInRole);
                          return (
                            <td
                              key={`${role.code}-${item.key}`}
                              className="py-3 px-3 text-center border-r last:border-r-0 border-slate-100 dark:border-white/5"
                            >
                              <input
                                type="checkbox"
                                aria-label={`${item.label} cho vai trò ${role.name}`}
                                checked={checked}
                                disabled={disabled}
                                title={
                                  isLockedAdmin
                                    ? "ADMIN luôn giữ toàn quyền hệ thống"
                                    : !callerCanGrant
                                    ? "Bạn không thể cấp quyền mà tài khoản của bạn chưa có"
                                    : undefined
                                }
                                onChange={() => handleToggleCell(role.code, "feature", item.key)}
                                className="h-4 w-4 rounded border-slate-300 text-emerald-600 focus:ring-emerald-500 cursor-pointer disabled:cursor-not-allowed disabled:opacity-60"
                              />
                            </td>
                          );
                        })}
                      </tr>
                    );
                  })}
                </>
              )}
            </tbody>
          </table>
        </div>
      </div>
    </section>
  );
};
