"use client";

import React, { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { User } from "@/types";
import { logoutUser } from "@/lib/auth";
import { FontSizePicker } from "@/components/FontSizePicker";
import { ThemeColorPicker } from "@/components/ThemeColorPicker";
import { AccountModal } from "@/components/AccountModal";
import {
  ArrowLeft,
  ChevronDown,
  KeyRound,
  LogOut,
  RefreshCw,
  Scissors,
  ShieldCheck,
  SlidersHorizontal,
  User as UserIcon,
  Users,
} from "lucide-react";

export type AdminSection = "users" | "roles" | "ai-keys";

export const ADMIN_SECTION_ITEMS: Array<{
  id: AdminSection;
  label: string;
  shortLabel: string;
}> = [
  { id: "users", label: "Quản lý người dùng", shortLabel: "Người dùng" },
  { id: "roles", label: "Role & Phân quyền", shortLabel: "Role & Quyền" },
  { id: "ai-keys", label: "Thiết lập Key API AI", shortLabel: "Key API AI" },
];

interface AdminHeaderProps {
  user: User;
  activeSection: AdminSection;
  onSelectSection: (section: AdminSection) => void;
  usersCount: number;
  rolesCount: number;
  configuredProvidersCount: number;
  totalProvidersCount: number;
  isRefreshing: boolean;
  onRefresh: () => void;
  themeColor?: string;
  onThemeColorChange?: (color: string, isDark: boolean) => void;
  onUserUpdate: (updatedUser: User) => void;
}

export const AdminHeader: React.FC<AdminHeaderProps> = ({
  user,
  activeSection,
  onSelectSection,
  usersCount,
  rolesCount,
  configuredProvidersCount,
  totalProvidersCount,
  isRefreshing,
  onRefresh,
  themeColor,
  onThemeColorChange,
  onUserUpdate,
}) => {
  const router = useRouter();
  const [showDropdown, setShowDropdown] = useState(false);
  const [accountModalOpen, setAccountModalOpen] = useState(false);
  const [accountModalTab, setAccountModalTab] = useState<"profile" | "password">("profile");
  const dropdownRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        setShowDropdown(false);
      }
    };
    document.addEventListener("mousedown", handleClickOutside);
    return () => document.removeEventListener("mousedown", handleClickOutside);
  }, []);

  const badgeForSection = (section: AdminSection): string => {
    if (section === "users") return String(usersCount);
    if (section === "roles") return String(rolesCount);
    return `${configuredProvidersCount}/${totalProvidersCount}`;
  };

  const iconForSection = (section: AdminSection) => {
    if (section === "users") return <Users className="w-3.5 h-3.5" />;
    if (section === "roles") return <SlidersHorizontal className="w-3.5 h-3.5" />;
    return <KeyRound className="w-3.5 h-3.5" />;
  };

  const openAccountModal = (tab: "profile" | "password") => {
    setAccountModalTab(tab);
    setAccountModalOpen(true);
    setShowDropdown(false);
  };

  const handleLogout = async () => {
    setShowDropdown(false);
    await logoutUser();
    router.push("/login");
  };

  const initial = (user.name || user.email || "A").trim().charAt(0).toUpperCase();

  return (
    <>
      <header className="sticky top-0 z-40 bg-white/90 dark:bg-slate-900/90 backdrop-blur-md border-b border-slate-200/80 dark:border-white/10 shadow-2xs">
        <div className="max-w-7xl mx-auto px-4 sm:px-8 py-2.5 flex flex-wrap items-center justify-between gap-3">
          {/* Brand + Back to Studio */}
          <div className="flex items-center gap-3">
            <button
              type="button"
              onClick={() => router.push("/")}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 dark:hover:bg-white/10 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer"
              title="Quay lại giao diện cắt ghép Studio"
            >
              <ArrowLeft className="w-3.5 h-3.5" />
              <span>Studio</span>
            </button>

            <div className="flex items-center gap-2.5">
              <div className="w-8 h-8 rounded-xl bg-gradient-to-tr from-indigo-600 to-violet-600 flex items-center justify-center text-white shadow-xs">
                <Scissors className="w-4 h-4" />
              </div>
              <div>
                <div className="flex items-center gap-2">
                  <h1 className="text-sm sm:text-base font-bold text-slate-900 dark:text-white tracking-tight">
                    AutoCut <span className="text-indigo-600 dark:text-indigo-400">Admin</span>
                  </h1>
                  <span className="hidden md:inline-flex items-center gap-1 px-2 py-0.5 rounded-full text-[11px] font-semibold bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border border-indigo-200/80 dark:border-indigo-800">
                    <ShieldCheck className="w-3 h-3" />
                    Quản trị hệ thống
                  </span>
                </div>
              </div>
            </div>
          </div>

          {/* Section Navigation */}
          <nav
            aria-label="Điều hướng trang quản trị"
            className="flex items-center gap-1.5 bg-slate-100/80 dark:bg-white/5 p-1 rounded-xl border border-slate-200/70 dark:border-white/10 overflow-x-auto max-w-full"
          >
            {ADMIN_SECTION_ITEMS.map((item) => {
              const active = activeSection === item.id;
              return (
                <button
                  key={item.id}
                  type="button"
                  onClick={() => onSelectSection(item.id)}
                  aria-current={active ? "page" : undefined}
                  className={`inline-flex items-center gap-1.5 px-3 py-1.5 rounded-lg text-xs font-semibold transition whitespace-nowrap cursor-pointer ${
                    active
                      ? "bg-white dark:bg-slate-800 text-indigo-700 dark:text-indigo-300 shadow-2xs border border-indigo-200/60 dark:border-indigo-700/50"
                      : "text-slate-600 dark:text-slate-300 hover:text-slate-900 dark:hover:text-white hover:bg-white/60 dark:hover:bg-white/10"
                  }`}
                >
                  {iconForSection(item.id)}
                  <span className="hidden lg:inline">{item.label}</span>
                  <span className="lg:hidden">{item.shortLabel}</span>
                  <span
                    className={`px-1.5 py-0.2 rounded-full text-[10px] font-mono tabular-nums ${
                      active
                        ? "bg-indigo-50 dark:bg-indigo-950/80 text-indigo-700 dark:text-indigo-300"
                        : "bg-white/80 dark:bg-white/10 text-slate-500 dark:text-slate-300"
                    }`}
                  >
                    {badgeForSection(item.id)}
                  </span>
                </button>
              );
            })}
          </nav>

          {/* Actions, Appearance Pickers & Account Menu */}
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={onRefresh}
              disabled={isRefreshing}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 rounded-xl border border-slate-200 dark:border-white/10 bg-white dark:bg-white/5 hover:bg-slate-50 dark:hover:bg-white/10 text-xs font-semibold text-slate-700 dark:text-slate-200 transition cursor-pointer disabled:opacity-50"
              title="Làm mới dữ liệu quản trị"
            >
              <RefreshCw className={`w-3.5 h-3.5 ${isRefreshing ? "animate-spin" : ""}`} />
              <span className="hidden sm:inline">Làm mới</span>
            </button>

            <FontSizePicker />

            <ThemeColorPicker currentColor={themeColor} onColorChange={onThemeColorChange} />

            {/* User Account Dropdown */}
            <div className="relative pl-1.5 border-l border-slate-200/80 dark:border-white/10" ref={dropdownRef}>
              <button
                type="button"
                onClick={() => setShowDropdown((prev) => !prev)}
                className="flex items-center gap-2 p-1 pl-1.5 pr-2 rounded-full hover:bg-slate-100/80 dark:hover:bg-white/10 transition border border-transparent hover:border-slate-200/80 dark:hover:border-white/10 cursor-pointer"
                aria-expanded={showDropdown}
                aria-haspopup="menu"
              >
                <div
                  className={`w-7 h-7 rounded-full bg-gradient-to-tr ${
                    user.avatarColor || "from-indigo-600 to-blue-600"
                  } flex items-center justify-center text-white text-xs font-bold shadow-xs`}
                >
                  {initial}
                </div>
                <span className="text-xs font-semibold text-slate-800 dark:text-slate-100 hidden sm:inline max-w-[130px] truncate">
                  {user.name || user.email}
                </span>
                <ChevronDown className="w-3.5 h-3.5 text-slate-400" />
              </button>

              {showDropdown && (
                <div
                  role="menu"
                  className="absolute right-0 mt-2 w-64 bg-white/95 dark:bg-slate-900/95 backdrop-blur-md border border-slate-200/90 dark:border-white/10 rounded-2xl shadow-xl p-2 z-50 text-xs text-slate-800 dark:text-slate-100"
                >
                  <div className="p-2.5 rounded-xl bg-slate-50 dark:bg-slate-800/80 border border-slate-100 dark:border-white/10 mb-1.5 flex items-center gap-2.5">
                    <div
                      className={`w-9 h-9 rounded-xl bg-gradient-to-tr ${
                        user.avatarColor || "from-indigo-600 to-blue-600"
                      } flex items-center justify-center text-white text-sm font-bold shadow-xs shrink-0`}
                    >
                      {initial}
                    </div>
                    <div className="overflow-hidden">
                      <div className="font-bold text-slate-900 dark:text-white truncate">{user.name}</div>
                      <div className="text-[10px] text-indigo-600 dark:text-indigo-400 font-semibold truncate">
                        {user.roleName || user.role}
                      </div>
                      <div className="text-[10px] text-slate-500 dark:text-slate-400 truncate">{user.email}</div>
                    </div>
                  </div>

                  <div className="space-y-0.5">
                    <button
                      type="button"
                      onClick={() => {
                        setShowDropdown(false);
                        router.push("/");
                      }}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-slate-700 dark:text-slate-200 hover:text-indigo-700 dark:hover:text-indigo-400 hover:bg-slate-100/80 dark:hover:bg-white/10 transition font-medium cursor-pointer"
                    >
                      <Scissors className="w-3.5 h-3.5 text-slate-400" />
                      <span>Quay lại Studio</span>
                    </button>

                    <button
                      type="button"
                      onClick={() => openAccountModal("profile")}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-slate-700 dark:text-slate-200 hover:text-indigo-700 dark:hover:text-indigo-400 hover:bg-slate-100/80 dark:hover:bg-white/10 transition font-medium cursor-pointer"
                    >
                      <UserIcon className="w-3.5 h-3.5 text-slate-400" />
                      <span>Thông tin tài khoản</span>
                    </button>

                    <button
                      type="button"
                      onClick={() => openAccountModal("password")}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-slate-700 dark:text-slate-200 hover:text-indigo-700 dark:hover:text-indigo-400 hover:bg-slate-100/80 dark:hover:bg-white/10 transition font-medium cursor-pointer"
                    >
                      <KeyRound className="w-3.5 h-3.5 text-slate-400" />
                      <span>Đổi mật khẩu</span>
                    </button>

                    <div className="my-1 border-t border-slate-100 dark:border-white/10" />

                    <button
                      type="button"
                      onClick={handleLogout}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-rose-600 hover:bg-rose-50 dark:hover:bg-rose-950/30 transition font-medium cursor-pointer"
                    >
                      <LogOut className="w-3.5 h-3.5" />
                      <span>Đăng xuất</span>
                    </button>
                  </div>
                </div>
              )}
            </div>
          </div>
        </div>
      </header>

      <AccountModal
        isOpen={accountModalOpen || Boolean(user.mustChangePassword)}
        initialTab={user.mustChangePassword ? "password" : accountModalTab}
        user={user}
        onClose={() => {
          if (!user.mustChangePassword) setAccountModalOpen(false);
        }}
        onUserUpdate={onUserUpdate}
      />
    </>
  );
};
