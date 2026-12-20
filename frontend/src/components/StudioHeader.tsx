"use client";

import React, { useState, useRef, useEffect } from "react";
import { User, SegmentsData } from "@/types";
import { formatDisplayPercent } from "@/lib/analysisProgress";
import { logoutUser } from "@/lib/auth";
import { useRouter } from "next/navigation";
import {
  Scissors,
  Download,
  Save,
  RefreshCw,
  LogOut,
  LogIn,
  User as UserIcon,
  KeyRound,
  ChevronDown,
  Sparkles,
  Loader2,
  Plus,
  ShieldCheck,
  PanelLeft,
  FolderOpen,
  Subtitles,
} from "lucide-react";
import type { SubtitleFormat } from "@/lib/subtitles";
import { AccountModal } from "@/components/AccountModal";
import { ThemeColorPicker } from "@/components/ThemeColorPicker";
import { FontSizePicker } from "@/components/FontSizePicker";
import { isAdminUser } from "@/lib/admin";

interface StudioHeaderProps {
  user: User | null;
  data: SegmentsData;
  backendOnline?: boolean;
  isRendering: boolean;
  isAnalyzing?: boolean;
  analysisProgress?: number;
  isSaving?: boolean;
  isDemo?: boolean;
  themeColor?: string;
  selectedExportCount?: number;
  isSidebarVisible?: boolean;
  isLibraryVisible?: boolean;
  onToggleSidebar?: () => void;
  onToggleLibrary?: () => void;
  onThemeColorChange?: (color: string, isDark: boolean) => void;
  onRefreshFromBackend?: () => void;
  onExport?: () => void;
  hasTranscript?: boolean;
  onDownloadSubtitles?: (format: SubtitleFormat) => void;
  onSave?: () => void;
  onRender?: () => void;
  onOpenAddVideo?: () => void;
  onAnalyzeAI?: () => void;
  onReAnalyzeAI?: () => void;
  onUserUpdate?: (user: User) => void;
}

export const StudioHeader: React.FC<StudioHeaderProps> = ({
  user,
  data,
  isRendering,
  isAnalyzing = false,
  analysisProgress = 0,
  isSaving = false,
  themeColor,
  selectedExportCount = 0,
  isSidebarVisible = true,
  isLibraryVisible = true,
  onToggleSidebar,
  onToggleLibrary,
  onThemeColorChange,
  onOpenAddVideo,
  onExport,
  hasTranscript = false,
  onDownloadSubtitles,
  onSave,
  onRender,
  onAnalyzeAI,
  onReAnalyzeAI,
  onUserUpdate,
}) => {
  const router = useRouter();
  const [showDropdown, setShowDropdown] = useState(false);
  const [showSubtitleMenu, setShowSubtitleMenu] = useState(false);
  const [accountModalOpen, setAccountModalOpen] = useState(false);
  const [accountModalTab, setAccountModalTab] = useState<"profile" | "password">("profile");

  const dropdownRef = useRef<HTMLDivElement>(null);
  const subtitleMenuRef = useRef<HTMLDivElement>(null);

  // Close dropdowns on outside click or Escape key
  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        setShowDropdown(false);
      }
      if (subtitleMenuRef.current && !subtitleMenuRef.current.contains(event.target as Node)) {
        setShowSubtitleMenu(false);
      }
    };
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        setShowDropdown(false);
        setShowSubtitleMenu(false);
      }
    };
    document.addEventListener("mousedown", handleClickOutside);
    document.addEventListener("keydown", handleKeyDown);
    return () => {
      document.removeEventListener("mousedown", handleClickOutside);
      document.removeEventListener("keydown", handleKeyDown);
    };
  }, []);

  const handleLogout = async () => {
    await logoutUser();
    router.push("/login");
  };

  const initial = user?.avatar || (user?.name ? user.name.charAt(0).toUpperCase() : "A");

  const openAccountModal = (tab: "profile" | "password") => {
    setAccountModalTab(tab);
    setAccountModalOpen(true);
    setShowDropdown(false);
  };

  return (
    <>
      <header className="min-h-14 py-1.5 bg-white/75 dark:bg-black/60 backdrop-blur-md border-b border-slate-200/80 dark:border-white/10 flex flex-wrap items-center justify-between gap-2 px-4 lg:px-6 select-none shrink-0 z-40 text-slate-800 dark:text-slate-100 shadow-[0_1px_2px_rgba(0,0,0,0.03)] relative transition-colors duration-200">
        {/* Left: Sidebar Toggles, LOGO & Badge */}
        <div className="flex items-center gap-2.5 sm:gap-3">
          {(onToggleSidebar || onToggleLibrary) && (
            <div className="flex items-center gap-1 pr-2 border-r border-slate-200/80 dark:border-white/10">
              {onToggleSidebar && (
                <button
                  type="button"
                  onClick={onToggleSidebar}
                  aria-expanded={isSidebarVisible}
                  aria-pressed={isSidebarVisible}
                  title={isSidebarVisible ? "Ẩn thanh Sidebar trái" : "Hiện thanh Sidebar trái"}
                  className={`p-1.5 rounded-xl border text-xs font-semibold transition cursor-pointer ${
                    isSidebarVisible
                      ? "bg-indigo-50/90 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border-indigo-200/80 dark:border-indigo-700/60"
                      : "bg-white/80 dark:bg-white/10 text-slate-600 dark:text-slate-300 border-slate-200/80 dark:border-white/10 hover:bg-white dark:hover:bg-white/20"
                  }`}
                >
                  <PanelLeft className="w-4 h-4" />
                </button>
              )}
              {onToggleLibrary && (
                <button
                  type="button"
                  onClick={onToggleLibrary}
                  aria-expanded={isLibraryVisible}
                  aria-pressed={isLibraryVisible}
                  title={
                    isLibraryVisible
                      ? "Ẩn cột Thư viện video để mở rộng trình phát"
                      : "Hiện cột Thư viện video"
                  }
                  className={`flex items-center gap-1.5 px-2.5 py-1.5 rounded-xl border text-xs font-semibold transition cursor-pointer ${
                    isLibraryVisible
                      ? "bg-indigo-50/90 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border-indigo-200/80 dark:border-indigo-700/60"
                      : "bg-white/80 dark:bg-white/10 text-slate-600 dark:text-slate-300 border-slate-200/80 dark:border-white/10 hover:bg-white dark:hover:bg-white/20"
                  }`}
                >
                  <FolderOpen className="w-3.5 h-3.5 shrink-0" />
                  <span className="hidden md:inline">Thư viện</span>
                </button>
              )}
            </div>
          )}

          <div className="flex items-center gap-2">
            <div className="w-8 h-8 rounded-xl bg-indigo-600 flex items-center justify-center text-white shadow-xs">
              <Scissors className="w-4 h-4" />
            </div>
            <span className="font-black tracking-wider text-sm text-slate-900 dark:text-white uppercase font-sans">
              AUTOCUT
            </span>

            {/* Trạng thái dữ liệu */}
            {data.mode === "raw" ? (
              <span className="text-[11px] font-semibold px-2.5 py-0.5 rounded-full bg-amber-50 dark:bg-amber-950/40 text-amber-700 dark:text-amber-300 border border-amber-200/80 dark:border-amber-700/60 flex items-center gap-1.5 ml-2">
                <span className="w-1.5 h-1.5 rounded-full bg-amber-500 animate-pulse" />
                Chưa phân tích AI
              </span>
            ) : (
              <span className="text-[11px] font-semibold px-2.5 py-0.5 rounded-full bg-emerald-50 dark:bg-emerald-950/40 text-emerald-700 dark:text-emerald-300 border border-emerald-200/80 dark:border-emerald-700/60 flex items-center gap-1.5 ml-2">
                <span className="w-1.5 h-1.5 rounded-full bg-emerald-500" />
                Đã phân tích bởi AI
              </span>
            )}
          </div>
        </div>

        {/* Right: Actions & User Account */}
        <div className="flex flex-wrap items-center justify-end gap-2 sm:gap-2.5">
          {/* Nút Phân Tích AI / Chạy Lại AI */}
          {(onAnalyzeAI || onReAnalyzeAI) && (
            <button
              onClick={data.mode === "raw" ? onAnalyzeAI : (onReAnalyzeAI || onAnalyzeAI)}
              disabled={isAnalyzing}
              title={
                data.mode === "raw"
                  ? "Phân tích AI để phân đoạn video"
                  : "Chạy lại AI (bỏ qua cache, yêu cầu bóc băng và phân đoạn thật)"
              }
              className={`flex items-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-xl transition shadow-2xs cursor-pointer ${
                data.mode === "raw"
                  ? "bg-gradient-to-r from-indigo-600 to-purple-600 text-white hover:from-indigo-700 hover:to-purple-700 shadow-indigo-200"
                  : "bg-indigo-50 hover:bg-indigo-100 text-indigo-700 border border-indigo-200 dark:bg-indigo-950/60 dark:text-indigo-300 dark:border-indigo-800"
              } disabled:opacity-50 disabled:cursor-not-allowed`}
            >
              {isAnalyzing ? (
                <div className="flex items-center gap-1.5">
                  <Loader2 className="w-3.5 h-3.5 animate-spin" />
                  <span className="tabular-nums">
                    Đang phân tích AI: {formatDisplayPercent(analysisProgress, analysisProgress >= 100)}%
                  </span>
                  <div className="w-12 bg-indigo-200 rounded-full h-1.5 overflow-hidden ml-1">
                    <div
                      className="bg-indigo-600 w-full h-full rounded-full transition-transform duration-150 ease-linear will-change-transform relative overflow-hidden"
                      style={{
                        transform: `translateX(${Math.min(100, Math.max(3, analysisProgress)) - 100}%)`,
                      }}
                    >
                      <div className="absolute inset-0 w-1/2 autocut-progress-shimmer pointer-events-none" />
                    </div>
                  </div>
                </div>
              ) : (
                <>
                  {data.mode === "raw" ? (
                    <Sparkles className="w-3.5 h-3.5 text-amber-300" />
                  ) : (
                    <RefreshCw className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
                  )}
                  <span>{data.mode === "raw" ? "Phân tích AI" : "Chạy lại AI"}</span>
                </>
              )}
            </button>
          )}

          {/* Nút Thêm Video trên Taskbar */}
          {onOpenAddVideo && (
            <button
              onClick={onOpenAddVideo}
              title="Thêm video từ liên kết URL hoặc tệp máy tính"
              className="flex items-center gap-1.5 text-xs font-bold px-3.5 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white shadow-xs transition hover:scale-102 active:scale-98"
            >
              <Plus className="w-3.5 h-3.5" />
              <span>Thêm Video</span>
            </button>
          )}

          {/* Nút Lưu Dự Án (Ctrl+S) */}
          {onSave && (
            <button
              onClick={onSave}
              disabled={isSaving}
              title="Lưu trạng thái dự án phân lập User và đồng bộ Cloudflare R2 (Ctrl + S)"
              className="flex items-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-lg bg-emerald-50 hover:bg-emerald-100 text-emerald-800 border border-emerald-300 shadow-2xs transition disabled:opacity-50"
            >
              {isSaving ? (
                <>
                  <RefreshCw className="w-3.5 h-3.5 text-emerald-600 animate-spin" />
                  <span className="hidden sm:inline">Đang lưu...</span>
                </>
              ) : (
                <>
                  <Save className="w-3.5 h-3.5 text-emerald-600" />
                  <span className="hidden sm:inline">Lưu (Ctrl+S)</span>
                </>
              )}
            </button>
          )}

          {/* Nút Tải Phụ Đề (.srt / .vtt) - F23 §6.5 */}
          {onDownloadSubtitles && (
            <div className="relative" ref={subtitleMenuRef}>
              <button
                type="button"
                onClick={() => setShowSubtitleMenu((prev) => !prev)}
                disabled={!hasTranscript}
                aria-haspopup="menu"
                aria-expanded={showSubtitleMenu}
                title={
                  hasTranscript
                    ? "Tải tệp phụ đề .srt hoặc .vtt từ transcript hiện tại"
                    : "Cần có transcript để xuất phụ đề"
                }
                className="flex items-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-xl bg-white dark:bg-white/10 hover:bg-slate-50 dark:hover:bg-white/20 text-slate-700 dark:text-slate-100 border border-slate-200 dark:border-white/10 shadow-2xs transition disabled:opacity-50 disabled:cursor-not-allowed cursor-pointer"
              >
                <Subtitles className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
                <span>Phụ đề</span>
                <ChevronDown className="w-3 h-3 text-slate-400 dark:text-slate-300" />
              </button>
              {showSubtitleMenu && hasTranscript && (
                <div
                  role="menu"
                  className="absolute right-0 mt-1.5 w-48 rounded-xl bg-white dark:bg-slate-900 border border-slate-200 dark:border-slate-700 shadow-xl py-1 z-50"
                >
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setShowSubtitleMenu(false);
                      onDownloadSubtitles("srt");
                    }}
                    className="w-full text-left px-3.5 py-2 text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-indigo-50 dark:hover:bg-indigo-950/60 hover:text-indigo-700 dark:hover:text-indigo-300 flex items-center justify-between cursor-pointer"
                  >
                    <span>Tải phụ đề (.srt)</span>
                    <span className="text-[10px] font-mono text-slate-400 dark:text-slate-500">YouTube/VLC</span>
                  </button>
                  <button
                    type="button"
                    role="menuitem"
                    onClick={() => {
                      setShowSubtitleMenu(false);
                      onDownloadSubtitles("vtt");
                    }}
                    className="w-full text-left px-3.5 py-2 text-xs font-semibold text-slate-700 dark:text-slate-200 hover:bg-indigo-50 dark:hover:bg-indigo-950/60 hover:text-indigo-700 dark:hover:text-indigo-300 flex items-center justify-between cursor-pointer"
                  >
                    <span>Tải phụ đề (.vtt)</span>
                    <span className="text-[10px] font-mono text-slate-400 dark:text-slate-500">WebVTT</span>
                  </button>
                </div>
              )}
            </div>
          )}

          {/* Nút Xuất JSON */}
          {onExport && (
            <button
              onClick={onExport}
              title="Tải tệp segments.json về máy tính"
              className="flex items-center gap-1.5 text-xs font-semibold px-3.5 py-1.5 rounded-xl bg-white hover:bg-slate-50 text-slate-700 border border-slate-200 shadow-2xs transition"
            >
              <Download className="w-3.5 h-3.5 text-slate-500" />
              <span>Xuất JSON</span>
            </button>
          )}

          {/* Export Button (Render video segments) */}
          {onRender && (
            <button
              onClick={onRender}
              disabled={isRendering}
              title={
                selectedExportCount > 0
                  ? `Chỉ cắt và xuất ${selectedExportCount} đoạn đang tích trên timeline`
                  : "Chọn các đoạn cần cắt & xuất video"
              }
              className="bg-indigo-600 hover:bg-indigo-700 text-white font-semibold text-xs px-4 py-2 rounded-xl shadow-xs transition flex items-center gap-1.5 disabled:opacity-50 cursor-pointer"
            >
              {isRendering ? (
                <>
                  <RefreshCw className="w-3.5 h-3.5 animate-spin" />
                  <span>Rendering...</span>
                </>
              ) : (
                <span>
                  {selectedExportCount > 0 ? `Export (${selectedExportCount} đoạn)` : "Export"}
                </span>
              )}
            </button>
          )}

          {/* Ô chỉnh cỡ chữ mặc định 14px ngay bên cạnh nút Export */}
          <FontSizePicker />

          {/* Ô Thay Đổi Màu Nền Trang Web (Hơn 16 màu sáng & tối + Tự chọn) */}
          <ThemeColorPicker
            currentColor={themeColor}
            onColorChange={onThemeColorChange}
          />

          {/* Nút Quản trị dành riêng cho ADMIN */}
          {isAdminUser(user) && (
            <button
              type="button"
              onClick={() => router.push("/admin")}
              title="Mở trang Quản trị hệ thống (Người dùng, Role & API Key AI)"
              className="flex items-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-xl bg-indigo-50 hover:bg-indigo-100 text-indigo-700 border border-indigo-200 dark:bg-indigo-950/60 dark:text-indigo-300 dark:border-indigo-800 shadow-2xs transition cursor-pointer"
            >
              <ShieldCheck className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
              <span className="hidden md:inline">Quản trị</span>
            </button>
          )}

          {/* Chưa đăng nhập: vẫn dùng Studio được, đây chỉ là lời mời nâng hạn mức */}
          {!user && (
            <div className="relative pl-2 border-l border-slate-200/80 dark:border-white/10">
              <button
                onClick={() => router.push("/login")}
                title="Đăng nhập để có hạn mức cao hơn khi phân tích AI và xuất video"
                className="flex items-center gap-1.5 px-3 py-1.5 rounded-full text-xs font-semibold text-white bg-indigo-600 hover:bg-indigo-700 transition cursor-pointer shadow-sm"
              >
                <LogIn className="w-3.5 h-3.5" />
                <span className="hidden sm:inline">Đăng nhập</span>
              </button>
            </div>
          )}

          {/* User Account Dropdown with Avatar */}
          {user && (
            <div className="relative pl-2 border-l border-slate-200/80 dark:border-white/10" ref={dropdownRef}>
              <button
                onClick={() => setShowDropdown(!showDropdown)}
                className="flex items-center gap-2 p-1 pl-1.5 pr-2 rounded-full hover:bg-slate-100/80 dark:hover:bg-white/10 transition border border-transparent hover:border-slate-200/80 dark:hover:border-white/10"
              >
                {/* Avatar Circle */}
                <div
                  className={`w-7 h-7 rounded-full bg-gradient-to-tr ${
                    user.avatarColor || "from-indigo-600 to-blue-600"
                  } flex items-center justify-center text-white text-xs font-bold shadow-xs ring-1 ring-white/40`}
                >
                  {initial}
                </div>

                {/* Account Name */}
                <span className="text-xs font-semibold text-slate-800 dark:text-slate-100 hidden sm:inline max-w-[120px] truncate">
                  {user.name}
                </span>

                <ChevronDown className="w-3.5 h-3.5 text-slate-400" />
              </button>

              {/* Dropdown Menu */}
              {showDropdown && (
                <div className="absolute right-0 mt-2 w-64 bg-white/95 dark:bg-slate-900/95 backdrop-blur-md border border-slate-200/90 dark:border-white/10 rounded-2xl shadow-xl p-2 z-50 text-xs animate-in fade-in duration-150 text-slate-800 dark:text-slate-100">
                  {/* User Profile Header in dropdown */}
                  <div className="p-2.5 rounded-xl bg-slate-50 dark:bg-slate-800/80 border border-slate-100 dark:border-white/10 mb-1.5 flex items-center gap-2.5">
                    <div
                      className={`w-9 h-9 rounded-xl bg-gradient-to-tr ${
                        user.avatarColor || "from-indigo-600 to-blue-600"
                      } flex items-center justify-center text-white text-sm font-bold shadow-xs shrink-0`}
                    >
                      {initial}
                    </div>
                    <div className="overflow-hidden">
                      <div className="font-bold text-slate-900 dark:text-white truncate text-xs">{user.name}</div>
                      <div className="text-[10px] text-indigo-600 dark:text-indigo-400 font-semibold truncate">{user.role}</div>
                      <div className="text-[10px] text-slate-500 dark:text-slate-400 truncate">{user.email}</div>
                    </div>
                  </div>

                  {/* Menu Options */}
                  <div className="space-y-0.5">
                    {isAdminUser(user) && (
                      <button
                        onClick={() => {
                          setShowDropdown(false);
                          router.push("/admin");
                        }}
                        className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-indigo-700 dark:text-indigo-300 bg-indigo-50/70 dark:bg-indigo-950/40 hover:bg-indigo-100/80 dark:hover:bg-indigo-900/50 transition font-semibold"
                      >
                        <ShieldCheck className="w-3.5 h-3.5 text-indigo-600 dark:text-indigo-400" />
                        <span>Quản trị Admin</span>
                      </button>
                    )}

                    <button
                      onClick={() => openAccountModal("profile")}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-slate-700 dark:text-slate-200 hover:text-indigo-700 dark:hover:text-indigo-400 hover:bg-slate-100/80 dark:hover:bg-white/10 transition font-medium"
                    >
                      <UserIcon className="w-3.5 h-3.5 text-slate-400" />
                      <span>Thông tin tài khoản</span>
                    </button>

                    <button
                      onClick={() => openAccountModal("password")}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-slate-700 dark:text-slate-200 hover:text-indigo-700 dark:hover:text-indigo-400 hover:bg-slate-100/80 dark:hover:bg-white/10 transition font-medium"
                    >
                      <KeyRound className="w-3.5 h-3.5 text-slate-400" />
                      <span>Đổi mật khẩu</span>
                    </button>

                    <div className="my-1 border-t border-slate-100 dark:border-white/10" />

                    <button
                      onClick={handleLogout}
                      className="w-full flex items-center gap-2 px-2.5 py-2 rounded-lg text-rose-600 hover:bg-rose-50 dark:hover:bg-rose-950/30 transition font-medium"
                    >
                      <LogOut className="w-3.5 h-3.5" />
                      <span>Đăng xuất</span>
                    </button>
                  </div>
                </div>
              )}
            </div>
          )}
        </div>
      </header>

      {/* Account Management Modal */}
      {user && (
        <AccountModal
          isOpen={accountModalOpen || Boolean(user.mustChangePassword)}
          initialTab={user.mustChangePassword ? "password" : accountModalTab}
          user={user}
          onClose={() => {
            if (!user.mustChangePassword) setAccountModalOpen(false);
          }}
          onUserUpdate={(updatedUser) => {
            if (onUserUpdate) onUserUpdate(updatedUser);
          }}
        />
      )}
    </>
  );
};
