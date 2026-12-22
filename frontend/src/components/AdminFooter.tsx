"use client";

import React from "react";
import { useRouter } from "next/navigation";
import { AdminSection, ADMIN_SECTION_ITEMS } from "@/components/AdminHeader";
import { Database, Scissors, ShieldCheck } from "lucide-react";

interface AdminFooterProps {
  activeSection: AdminSection;
  onSelectSection: (section: AdminSection) => void;
  canPersistToDb: boolean;
  currentRoleLabel: string;
}

export const AdminFooter: React.FC<AdminFooterProps> = ({
  activeSection,
  onSelectSection,
  canPersistToDb,
  currentRoleLabel,
}) => {
  const router = useRouter();

  return (
    <footer className="mt-auto border-t border-slate-200/80 dark:border-white/10 bg-white/85 dark:bg-slate-900/85 backdrop-blur-md shrink-0">
      <div className="w-full px-4 sm:px-6 lg:px-8 py-4 flex flex-col lg:flex-row items-start lg:items-center justify-between gap-4 text-xs text-slate-500 dark:text-slate-400">
        {/* Brand Summary */}
        <div className="flex items-center gap-3">
          <div className="w-8 h-8 rounded-xl bg-slate-900 dark:bg-indigo-600 flex items-center justify-center text-white shrink-0">
            <Scissors className="w-4 h-4" />
          </div>
          <div>
            <p className="font-bold text-slate-800 dark:text-slate-100">
              AutoCut AI Studio — Bảng Quản Trị
            </p>
            <p className="text-[11px] text-slate-500 dark:text-slate-400 mt-0.5">
              Quản lý tài khoản, phân quyền Role tùy chỉnh và khoá API AI tập trung.
            </p>
          </div>
        </div>

        {/* Quick Navigation */}
        <nav
          aria-label="Điều hướng nhanh cuối trang quản trị"
          className="flex flex-wrap items-center gap-x-4 gap-y-1.5 font-medium"
        >
          <button
            type="button"
            onClick={() => router.push("/")}
            className="text-slate-600 dark:text-slate-300 hover:text-indigo-600 dark:hover:text-indigo-400 transition cursor-pointer"
          >
            Quay lại Studio
          </button>

          {ADMIN_SECTION_ITEMS.map((item) => (
            <button
              key={item.id}
              type="button"
              onClick={() => onSelectSection(item.id)}
              className={`transition cursor-pointer ${
                activeSection === item.id
                  ? "text-indigo-600 dark:text-indigo-400 font-semibold"
                  : "text-slate-600 dark:text-slate-300 hover:text-indigo-600 dark:hover:text-indigo-400"
              }`}
            >
              {item.label}
            </button>
          ))}
        </nav>

        {/* System Status & Copyright */}
        <div className="flex flex-wrap items-center gap-3 text-[11px]">
          <span
            className={`inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full border font-medium ${
              canPersistToDb
                ? "bg-emerald-50 dark:bg-emerald-950/40 border-emerald-200 dark:border-emerald-800 text-emerald-700 dark:text-emerald-300"
                : "bg-amber-50 dark:bg-amber-950/40 border-amber-200 dark:border-amber-800 text-amber-700 dark:text-amber-300"
            }`}
          >
            <Database className="w-3 h-3" />
            <span>{canPersistToDb ? "Lưu khoá AI trên DB" : "Chế độ .env"}</span>
          </span>

          <span className="inline-flex items-center gap-1 px-2.5 py-1 rounded-full bg-slate-100 dark:bg-white/5 border border-slate-200/80 dark:border-white/10 text-slate-600 dark:text-slate-300 font-semibold">
            <ShieldCheck className="w-3 h-3 text-indigo-500" />
            <span>{currentRoleLabel}</span>
          </span>

          <span className="text-slate-400 dark:text-slate-500">
            © {new Date().getFullYear()} AutoCut AI
          </span>
        </div>
      </div>
    </footer>
  );
};
