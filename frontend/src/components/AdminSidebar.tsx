"use client";

import React from "react";
import { AdminRoleItem } from "@/lib/admin";
import {
  ADMIN_SECTION_ITEMS,
  AdminSection,
  AdminSectionCounts,
  adminSectionBadge,
  adminSectionIcon,
} from "@/components/AdminHeader";
import { FontSizePicker } from "@/components/FontSizePicker";
import { ChevronRight, Plus, X } from "lucide-react";

interface AdminSidebarProps {
  activeSection: AdminSection;
  onSelectSection: (section: AdminSection) => void;
  onCreateRole: () => void;
  roles: AdminRoleItem[];
  selectedRoleCode: string;
  onSelectRole: (role: AdminRoleItem) => void;
  usersCount: number;
  rolesCount: number;
  featuresCount: number;
  configuredProvidersCount: number;
  totalProvidersCount: number;
  isOpenMobile: boolean;
  onCloseMobile: () => void;
}

export const AdminSidebar: React.FC<AdminSidebarProps> = ({
  activeSection,
  onSelectSection,
  onCreateRole,
  roles,
  selectedRoleCode,
  onSelectRole,
  usersCount,
  rolesCount,
  featuresCount,
  configuredProvidersCount,
  totalProvidersCount,
  isOpenMobile,
  onCloseMobile,
}) => {
  const sectionCounts: AdminSectionCounts = {
    users: usersCount,
    roles: rolesCount,
    features: featuresCount,
    configuredProviders: configuredProvidersCount,
    totalProviders: totalProvidersCount,
  };

  const badgeForSection = (section: AdminSection): string =>
    adminSectionBadge(section, sectionCounts);

  const iconForSection = (section: AdminSection) => adminSectionIcon(section, "w-4 h-4 shrink-0");

  // Drawer mobile: đóng bằng Escape và khoá cuộn nền, để bàn phím không bị kẹt sau lớp phủ.
  React.useEffect(() => {
    if (!isOpenMobile) return;
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") onCloseMobile();
    };
    document.addEventListener("keydown", onKeyDown);
    const previousOverflow = document.body.style.overflow;
    document.body.style.overflow = "hidden";
    return () => {
      document.removeEventListener("keydown", onKeyDown);
      document.body.style.overflow = previousOverflow;
    };
  }, [isOpenMobile, onCloseMobile]);

  const renderSidebarBody = (isMobileDrawer: boolean) => (
    <div className="flex flex-col h-full p-4 space-y-5">
      {isMobileDrawer && (
        <div className="flex items-center justify-between gap-2 pb-3 border-b border-slate-200/80 dark:border-white/10">
          <span className="text-sm font-bold text-slate-900 dark:text-white">
            Điều hướng Quản trị
          </span>
          <button
            type="button"
            onClick={onCloseMobile}
            aria-label="Đóng thanh điều hướng"
            className="p-1.5 rounded-lg text-slate-500 hover:text-slate-900 dark:hover:text-white hover:bg-slate-100 dark:hover:bg-white/10 cursor-pointer"
          >
            <X className="w-4 h-4" />
          </button>
        </div>
      )}

      {/* Primary Vertical Menu */}
      <nav aria-label="Menu quản trị hệ thống" className="space-y-1.5">
        <div className="px-2 pb-1 text-[11px] font-bold uppercase tracking-wider text-slate-400 dark:text-slate-500">
          Khu vực quản trị
        </div>
        {ADMIN_SECTION_ITEMS.map((item) => {
          const active = activeSection === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => {
                onSelectSection(item.id);
                onCloseMobile();
              }}
              aria-current={active ? "page" : undefined}
              className={`w-full text-left px-3 py-2.5 rounded-xl border transition flex items-start justify-between gap-2 cursor-pointer ${
                active
                  ? "bg-indigo-50/90 dark:bg-indigo-950/60 border-indigo-200 dark:border-indigo-700/70 text-indigo-800 dark:text-indigo-200 shadow-sm"
                  : "bg-transparent border-transparent text-slate-700 dark:text-slate-300 hover:bg-slate-100/80 dark:hover:bg-white/5 hover:border-slate-200/70 dark:hover:border-white/10"
              }`}
            >
              <div className="flex items-start gap-2.5 min-w-0">
                <span
                  className={`mt-0.5 ${
                    active ? "text-indigo-600 dark:text-indigo-400" : "text-slate-400 dark:text-slate-500"
                  }`}
                >
                  {iconForSection(item.id)}
                </span>
                <div className="min-w-0">
                  <div className="text-xs font-bold leading-snug truncate">{item.label}</div>
                  <div className="text-[11px] text-slate-500 dark:text-slate-400 truncate mt-0.5">
                    {item.description}
                  </div>
                </div>
              </div>
              <span
                className={`px-2 py-0.5 rounded-full text-[11px] font-mono font-semibold tabular-nums shrink-0 ${
                  active
                    ? "bg-indigo-600 text-white"
                    : "bg-slate-100 dark:bg-white/10 text-slate-600 dark:text-slate-300"
                }`}
              >
                {badgeForSection(item.id)}
              </span>
            </button>
          );
        })}
      </nav>

      {/* Quick Create Role CTA */}
      <button
        type="button"
        onClick={() => {
          onCreateRole();
          onCloseMobile();
        }}
        className="w-full inline-flex items-center justify-center gap-2 px-3.5 py-2.5 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shadow-sm transition cursor-pointer"
      >
        <Plus className="w-4 h-4 shrink-0" />
        <span>Thêm Role mới</span>
      </button>

      {/* Live Roles Quick List */}
      <div className="flex-1 min-h-0 flex flex-col border-t border-slate-200/80 dark:border-white/10 pt-4 space-y-2">
        <div className="flex items-center justify-between px-2">
          <span className="text-[11px] font-bold uppercase tracking-wider text-slate-400 dark:text-slate-500">
            Vai trò hiện có ({roles.length})
          </span>
          <button
            type="button"
            onClick={() => {
              onSelectSection("features");
              onCloseMobile();
            }}
            className="text-[11px] font-semibold text-indigo-600 dark:text-indigo-400 hover:underline cursor-pointer"
          >
            Tính năng
          </button>
        </div>

        <div className="space-y-1 overflow-y-auto pr-0.5">
          {roles.map((role) => {
            const isSelected = activeSection === "roles" && selectedRoleCode === role.code;
            return (
              <button
                key={role.code}
                type="button"
                onClick={() => {
                  onSelectRole(role);
                  onCloseMobile();
                }}
                className={`w-full text-left px-2.5 py-2 rounded-xl border transition flex items-center justify-between gap-2 cursor-pointer ${
                  isSelected
                    ? "bg-indigo-50/70 dark:bg-indigo-950/40 border-indigo-300 dark:border-indigo-700 text-indigo-800 dark:text-indigo-200"
                    : "border-transparent hover:bg-slate-100/70 dark:hover:bg-white/5 text-slate-700 dark:text-slate-300"
                }`}
              >
                <div className="min-w-0">
                  <div className="text-xs font-semibold truncate">{role.name}</div>
                  <div className="text-[11px] text-slate-500 dark:text-slate-400 font-mono truncate">
                    {role.code} · {role.userCount} user
                  </div>
                </div>
                <ChevronRight className="w-3.5 h-3.5 text-slate-400 shrink-0" />
              </button>
            );
          })}
        </div>
      </div>

      {isMobileDrawer && (
        <div className="sm:hidden pt-3 border-t border-slate-200/80 dark:border-white/10 flex items-center justify-between gap-2">
          <span className="text-xs font-medium text-slate-600 dark:text-slate-300">Cỡ chữ</span>
          <FontSizePicker />
        </div>
      )}
    </div>
  );

  return (
    <>
      {/* Mobile / Tablet Quick Horizontal Strip so navigation is immediately accessible */}
      <div className="lg:hidden bg-white/90 dark:bg-slate-900/90 border-b border-slate-200/80 dark:border-white/10 px-3 py-2 flex items-center gap-1.5 overflow-x-auto shrink-0">
        {ADMIN_SECTION_ITEMS.map((item) => {
          const active = activeSection === item.id;
          return (
            <button
              key={item.id}
              type="button"
              onClick={() => onSelectSection(item.id)}
              className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl text-xs font-semibold whitespace-nowrap border transition cursor-pointer shrink-0 ${
                active
                  ? "bg-indigo-600 text-white border-indigo-600 shadow-sm"
                  : "bg-slate-50 dark:bg-white/5 text-slate-700 dark:text-slate-200 border-slate-200/80 dark:border-white/10"
              }`}
            >
              {iconForSection(item.id)}
              <span>{item.shortLabel}</span>
              <span
                className={`px-1.5 py-0.5 rounded-full text-[11px] font-mono tabular-nums ${
                  active ? "bg-white/20 text-white" : "bg-slate-200/70 dark:bg-white/10"
                }`}
              >
                {badgeForSection(item.id)}
              </span>
            </button>
          );
        })}

        <button
          type="button"
          onClick={onCreateRole}
          className="inline-flex items-center gap-1 px-3 py-1.5 rounded-xl text-xs font-semibold whitespace-nowrap bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border border-indigo-200 dark:border-indigo-700 cursor-pointer shrink-0"
        >
          <Plus className="w-3.5 h-3.5" />
          <span>Role mới</span>
        </button>
      </div>

      {/* Desktop Sticky Vertical Left Sidebar */}
      <aside
        aria-label="Thanh điều hướng quản trị"
        className="hidden lg:flex lg:flex-col w-64 xl:w-72 shrink-0 bg-white/85 dark:bg-slate-900/85 backdrop-blur-md border-r border-slate-200/80 dark:border-white/10 lg:sticky lg:top-14 lg:h-[calc(100vh-3.5rem)] lg:overflow-y-auto"
      >
        {renderSidebarBody(false)}
      </aside>

      {/* Mobile Slide-Over Drawer */}
      {isOpenMobile && (
        <div className="fixed inset-0 z-50 lg:hidden flex">
          <div
            className="fixed inset-0 bg-slate-950/45 backdrop-blur-sm"
            onClick={onCloseMobile}
            aria-hidden="true"
          />
          <aside
            role="dialog"
            aria-modal="true"
            aria-label="Thanh điều hướng quản trị di động"
            className="relative z-10 w-72 max-w-[85vw] h-full bg-white dark:bg-slate-900 border-r border-slate-200 dark:border-white/10 shadow-2xl overflow-y-auto"
          >
            {renderSidebarBody(true)}
          </aside>
        </div>
      )}
    </>
  );
};
