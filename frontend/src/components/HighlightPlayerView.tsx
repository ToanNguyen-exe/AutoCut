"use client";

import React, { useState, useEffect, useMemo, useRef, useCallback } from "react";
import { Segment, TranscriptData, JoinedVideoClip } from "@/types";
import { formatTime } from "@/lib/utils";
import { formatDisplayPercent } from "@/lib/analysisProgress";
import { resolvePlayableVideoUrl } from "@/lib/videoLibrary";
import { getVideoBlob } from "@/lib/videoStorage";
import { resolveProtectedStreamUrl } from "@/lib/api";
import { extractSha256FromStreamUrl } from "@/lib/mergeSelection";
import {
  clampSeekTarget,
  findActiveJoinedClip,
  shouldApplyExternalSeek,
  shouldClearPendingSeek,
  shouldIgnoreStaleTimeUpdate,
} from "@/lib/playbackSync";
import {
  rankHighlightSegments,
  computeHighlightPlaylistTiming,
  mapReelTimeToTimelineTime,
  mapTimelineTimeToReelTime,
  findNextHighlightPlaybackAction,
  findActiveHighlightSentence,
  HighlightSegmentItem,
} from "@/lib/highlightReel";
import {
  Sparkles,
  Play,
  Pause,
  SkipBack,
  SkipForward,
  Subtitles,
  Volume2,
  VolumeX,
  Maximize2,
  Pin,
  PinOff,
  RotateCcw,
  Film,
  Clock,
  ArrowLeft,
  SlidersHorizontal,
} from "lucide-react";

interface HighlightPlayerViewProps {
  segments: Segment[];
  transcript?: TranscriptData;
  videoTitle: string;
  externalVideoUrl?: string | null;
  joinedVideos?: JoinedVideoClip[];
  totalDuration: number;
  manualHighlights: Record<string, boolean>;
  autoPlaySignal?: number;
  isAnalyzing?: boolean;
  analysisProgress?: number;
  analysisStep?: string;
  onToggleHighlight: (segmentId: string, nextPinned: boolean) => void;
  onResetManualHighlights: () => void;
  onSwitchToStudio: () => void;
  onOpenSegmentInStudio?: (segment: Segment) => void;
  onAnalyzeAI?: () => void;
}

const SPEED_OPTIONS = [1, 1.25, 1.5, 2] as const;

export const HighlightPlayerView: React.FC<HighlightPlayerViewProps> = ({
  segments,
  transcript,
  videoTitle,
  externalVideoUrl,
  joinedVideos = [],
  totalDuration,
  manualHighlights,
  autoPlaySignal = 0,
  isAnalyzing = false,
  analysisProgress = 0,
  analysisStep = "",
  onToggleHighlight,
  onResetManualHighlights,
  onSwitchToStudio,
  onOpenSegmentInStudio,
  onAnalyzeAI,
}) => {
  const { allItems, highlights } = useMemo(
    () => rankHighlightSegments(segments, transcript, manualHighlights),
    [segments, transcript, manualHighlights]
  );

  const timing = useMemo(
    () => computeHighlightPlaylistTiming(highlights, totalDuration),
    [highlights, totalDuration]
  );

  const [highlightTime, setHighlightTime] = useState<number>(() =>
    highlights.length > 0 ? highlights[0].segment.start : 0
  );
  const [isPlaying, setIsPlaying] = useState<boolean>(false);
  const [reelEnded, setReelEnded] = useState<boolean>(false);
  const [playbackRate, setPlaybackRate] = useState<number>(1);
  const [isMuted, setIsMuted] = useState<boolean>(false);
  const [showSubtitles, setShowSubtitles] = useState<boolean>(true);
  const [needsUserUnmute, setNeedsUserUnmute] = useState<boolean>(false);
  const [videoLoadError, setVideoLoadError] = useState<string | null>(null);
  const [panelTab, setPanelTab] = useState<"playlist" | "all">("playlist");

  const videoRef = useRef<HTMLVideoElement>(null);
  const stageRef = useRef<HTMLDivElement>(null);
  const lastReportedTimeRef = useRef<number | null>(null);
  const pendingSeekRef = useRef<{ target: number; setAt: number } | null>(null);
  const lastSeekAtRef = useRef<number>(0);
  const ticketRefreshedForUrlRef = useRef<string | null>(null);
  const lastAutoSignalRef = useRef<number>(0);
  const prevHighlightsKeyRef = useRef<string>("");

  const highlightsRef = useRef(highlights);
  highlightsRef.current = highlights;
  const highlightTimeRef = useRef(highlightTime);
  highlightTimeRef.current = highlightTime;

  // Giữ mốc phát nằm gọn trong danh sách highlight hiện hành khi segments/pin thay đổi
  useEffect(() => {
    const key = highlights.map((h) => h.segment.id).join("|");
    const listChanged = prevHighlightsKeyRef.current !== key;
    prevHighlightsKeyRef.current = key;

    if (highlights.length === 0) {
      setIsPlaying(false);
      return;
    }
    const check = findNextHighlightPlaybackAction(highlights, highlightTimeRef.current);
    if (check.action === "jump") {
      setHighlightTime(check.targetTime);
      setReelEnded(false);
    } else if (check.action === "ended" && listChanged) {
      setHighlightTime(highlights[0].segment.start);
      setReelEnded(false);
    }
  }, [highlights]);

  // Kích hoạt phát tự động ngay từ đầu khi người dùng bấm "Phát Highlight ngay"
  useEffect(() => {
    if (autoPlaySignal > 0 && autoPlaySignal !== lastAutoSignalRef.current) {
      lastAutoSignalRef.current = autoPlaySignal;
      if (highlights.length > 0) {
        setHighlightTime(highlights[0].segment.start);
        setReelEnded(false);
        setIsPlaying(true);
      }
    }
  }, [autoPlaySignal, highlights]);

  const { activeClip } = useMemo(
    () => findActiveJoinedClip(joinedVideos, highlightTime),
    [joinedVideos, highlightTime]
  );

  const activeClipRef = useRef(activeClip);
  activeClipRef.current = activeClip;

  const rawUrl = activeClip?.url || externalVideoUrl || null;
  const activeVideoUrl = useMemo(() => {
    const fileName = activeClip?.fileName || activeClip?.title || videoTitle || "Bai08_Ep_kieu_du_lieu.mp4";
    if (!rawUrl) {
      return resolvePlayableVideoUrl(undefined, fileName);
    }
    if (rawUrl.startsWith("blob:")) {
      return rawUrl;
    }
    return resolvePlayableVideoUrl(rawUrl, fileName);
  }, [rawUrl, activeClip, videoTitle]);

  const [videoSrc, setVideoSrc] = useState<string | null>(activeVideoUrl);

  useEffect(() => {
    if (activeVideoUrl) {
      lastReportedTimeRef.current = null;
      pendingSeekRef.current = null;
      ticketRefreshedForUrlRef.current = null;
      setVideoSrc(activeVideoUrl);
      setVideoLoadError(null);
    }
  }, [activeVideoUrl]);

  const localTargetTime = activeClip
    ? Math.max(0, Math.min(activeClip.duration, highlightTime - activeClip.startOffset))
    : highlightTime;

  const activeHighlightIndex = useMemo(() => {
    if (highlights.length === 0) return -1;
    const idx = highlights.findIndex(
      (h) => highlightTime >= h.segment.start - 0.15 && highlightTime <= h.segment.end + 0.05
    );
    return idx >= 0 ? idx : 0;
  }, [highlights, highlightTime]);

  const activeHighlight: HighlightSegmentItem | null =
    activeHighlightIndex >= 0 ? highlights[activeHighlightIndex] : null;

  const activeSentence = useMemo(
    () => findActiveHighlightSentence(transcript?.sentences, highlightTime),
    [transcript, highlightTime]
  );

  const reelCurrentTime = useMemo(
    () => mapTimelineTimeToReelTime(timing.entries, highlightTime),
    [timing.entries, highlightTime]
  );

  const applySeekToVideo = useCallback((video: HTMLVideoElement, localSec: number) => {
    const clamped = clampSeekTarget(localSec, video.duration);
    pendingSeekRef.current = { target: clamped, setAt: Date.now() };
    lastReportedTimeRef.current = null;
    lastSeekAtRef.current = Date.now();
    video.currentTime = clamped;
  }, []);

  const jumpToTimelineTime = useCallback(
    (timelineSec: number, startPlay = true) => {
      const clamped = Math.max(0, Number(timelineSec.toFixed(2)));
      setReelEnded(false);
      setHighlightTime(clamped);
      if (startPlay) {
        setIsPlaying(true);
      }
      const video = videoRef.current;
      if (video && video.readyState >= 1) {
        const clip = activeClipRef.current;
        const localSec = clip
          ? Math.max(0, Math.min(clip.duration, clamped - clip.startOffset))
          : clamped;
        applySeekToVideo(video, localSec);
      }
    },
    [applySeekToVideo]
  );

  const handleTogglePlay = useCallback(() => {
    if (highlights.length === 0) return;
    if (reelEnded) {
      jumpToTimelineTime(highlights[0].segment.start, true);
      return;
    }
    setIsPlaying((prev) => !prev);
  }, [highlights, reelEnded, jumpToTimelineTime]);

  const handleStepHighlight = useCallback(
    (delta: number) => {
      if (highlights.length === 0) return;
      const baseIdx = activeHighlightIndex >= 0 ? activeHighlightIndex : 0;
      const nextIdx = Math.max(0, Math.min(highlights.length - 1, baseIdx + delta));
      jumpToTimelineTime(highlights[nextIdx].segment.start, true);
    },
    [highlights, activeHighlightIndex, jumpToTimelineTime]
  );

  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;
    video.muted = isMuted;
    video.volume = isMuted ? 0 : 1;
    video.playbackRate = playbackRate;
  }, [isMuted, playbackRate]);

  useEffect(() => {
    const video = videoRef.current;
    if (!video) return;

    if (isPlaying) {
      const decision = findNextHighlightPlaybackAction(
        highlightsRef.current,
        highlightTimeRef.current
      );
      if (decision.action === "empty") {
        setIsPlaying(false);
        return;
      }
      if (decision.action === "ended") {
        const firstStart = highlightsRef.current[0].segment.start;
        setReelEnded(false);
        setHighlightTime(firstStart);
        const clip = activeClipRef.current;
        const localSec = clip
          ? Math.max(0, Math.min(clip.duration, firstStart - clip.startOffset))
          : firstStart;
        applySeekToVideo(video, localSec);
      } else if (decision.action === "jump") {
        setHighlightTime(decision.targetTime);
        const clip = activeClipRef.current;
        const localSec = clip
          ? Math.max(0, Math.min(clip.duration, decision.targetTime - clip.startOffset))
          : decision.targetTime;
        applySeekToVideo(video, localSec);
      }

      video
        .play()
        .then(() => setNeedsUserUnmute(false))
        .catch(() => {
          if (videoRef.current) {
            videoRef.current.muted = true;
            videoRef.current
              .play()
              .then(() => setNeedsUserUnmute(true))
              .catch(() => {});
          }
        });
    } else {
      video.pause();
    }
  }, [isPlaying, applySeekToVideo]);

  useEffect(() => {
    const video = videoRef.current;
    if (!video || video.readyState < 1) return;

    const clampedTarget = clampSeekTarget(localTargetTime, video.duration);
    if (
      !shouldApplyExternalSeek(
        video.currentTime,
        clampedTarget,
        lastReportedTimeRef.current,
        highlightTime
      )
    ) {
      if (
        lastReportedTimeRef.current !== null &&
        Math.abs(highlightTime - lastReportedTimeRef.current) < 0.05
      ) {
        lastReportedTimeRef.current = null;
      }
      return;
    }

    const elapsedSinceSeek = Date.now() - lastSeekAtRef.current;
    if (!video.seeking && elapsedSinceSeek >= 80) {
      applySeekToVideo(video, clampedTarget);
    }
  }, [localTargetTime, highlightTime, applySeekToVideo]);

  const handleLoadedMetadata = () => {
    const video = videoRef.current;
    if (!video) return;
    const initialSeek = clampSeekTarget(localTargetTime, video.duration);
    if (initialSeek > 0) {
      pendingSeekRef.current = { target: initialSeek, setAt: Date.now() };
    } else {
      pendingSeekRef.current = null;
    }
    video.currentTime = initialSeek;
    video.playbackRate = playbackRate;
    video.muted = isMuted;
    video.volume = isMuted ? 0 : 1;

    if (isPlaying) {
      video
        .play()
        .then(() => setNeedsUserUnmute(false))
        .catch(() => {
          if (videoRef.current) {
            videoRef.current.muted = true;
            videoRef.current
              .play()
              .then(() => setNeedsUserUnmute(true))
              .catch(() => {});
          }
        });
    }
  };

  const handleSeeked = () => {
    const video = videoRef.current;
    if (!video) return;
    const pending = pendingSeekRef.current;
    if (
      pending &&
      shouldClearPendingSeek(
        video.currentTime,
        pending.target,
        video.seeking,
        Date.now() - pending.setAt
      )
    ) {
      pendingSeekRef.current = null;
    }
  };

  const handleTimeUpdate = () => {
    const video = videoRef.current;
    if (!video || !isPlaying || video.readyState < 2 || video.seeking) return;

    const current = video.currentTime;
    const pending = pendingSeekRef.current;
    if (
      pending &&
      shouldIgnoreStaleTimeUpdate(current, pending.target, Date.now() - pending.setAt)
    ) {
      return;
    }
    pendingSeekRef.current = null;

    const timelineSec = activeClip
      ? Number((activeClip.startOffset + current).toFixed(2))
      : Number(current.toFixed(2));

    const nextAction = findNextHighlightPlaybackAction(highlights, timelineSec);

    if (nextAction.action === "jump") {
      const localSec = activeClip
        ? Math.max(0, Math.min(activeClip.duration, nextAction.targetTime - activeClip.startOffset))
        : nextAction.targetTime;
      applySeekToVideo(video, localSec);
      lastReportedTimeRef.current = nextAction.targetTime;
      setHighlightTime(nextAction.targetTime);
      return;
    }

    if (nextAction.action === "ended" || nextAction.action === "empty") {
      video.pause();
      setIsPlaying(false);
      setReelEnded(true);
      lastReportedTimeRef.current = nextAction.targetTime;
      setHighlightTime(nextAction.targetTime);
      return;
    }

    if (Math.abs(timelineSec - highlightTime) >= 0.12) {
      lastReportedTimeRef.current = timelineSec;
      setHighlightTime(timelineSec);
    }
  };

  const handleEnded = () => {
    const video = videoRef.current;
    if (!video) return;
    const nextAfterEnd = findNextHighlightPlaybackAction(highlights, highlightTime + 0.25);
    if (nextAfterEnd.action === "jump") {
      jumpToTimelineTime(nextAfterEnd.targetTime, true);
      return;
    }
    setIsPlaying(false);
    setReelEnded(true);
  };

  const handleVideoError = async () => {
    const fileName =
      activeClip?.fileName || activeClip?.title || videoTitle || "Bai08_Ep_kieu_du_lieu.mp4";
    pendingSeekRef.current = { target: localTargetTime, setAt: Date.now() };

    if (
      videoSrc &&
      videoSrc.includes("/api/video/stream/") &&
      ticketRefreshedForUrlRef.current !== videoSrc
    ) {
      try {
        const refreshedUrl = await resolveProtectedStreamUrl(videoSrc, true);
        if (refreshedUrl && refreshedUrl !== videoSrc) {
          ticketRefreshedForUrlRef.current = refreshedUrl;
          setVideoSrc(refreshedUrl);
          setVideoLoadError(null);
          return;
        }
      } catch {
        // Thử tiếp nguồn dự phòng
      }
    }

    try {
      const blob = await getVideoBlob(fileName);
      if (blob) {
        const freshBlobUrl = URL.createObjectURL(blob);
        if (videoSrc !== freshBlobUrl) {
          setVideoSrc(freshBlobUrl);
          setVideoLoadError(null);
          return;
        }
      }
    } catch {
      // ignore
    }

    const streamHash =
      extractSha256FromStreamUrl(rawUrl) || extractSha256FromStreamUrl(videoSrc);
    const apiStreamUrl = streamHash
      ? `/api/stream?file=${encodeURIComponent(fileName)}&hash=${encodeURIComponent(streamHash)}`
      : `/api/stream?file=${encodeURIComponent(fileName)}`;

    if (videoSrc !== apiStreamUrl) {
      setVideoSrc(apiStreamUrl);
      setVideoLoadError(null);
    } else {
      setVideoLoadError(
        "Không thể tải luồng video hiện tại. Hãy thử tải lại hoặc quay về Studio để kiểm tra file."
      );
    }
  };

  const handleUserUnmute = () => {
    if (!videoRef.current) return;
    videoRef.current.muted = false;
    videoRef.current.volume = 1;
    setIsMuted(false);
    setNeedsUserUnmute(false);
  };

  const handleScrubBarClick = (e: React.MouseEvent<HTMLDivElement>) => {
    if (timing.totalHighlightDuration <= 0 || timing.entries.length === 0) return;
    const rect = e.currentTarget.getBoundingClientRect();
    const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / Math.max(1, rect.width)));
    const targetReelSec = ratio * timing.totalHighlightDuration;
    const targetTimelineSec = mapReelTimeToTimelineTime(timing.entries, targetReelSec);
    jumpToTimelineTime(targetTimelineSec, true);
  };

  const toggleFullscreen = () => {
    if (!stageRef.current) return;
    try {
      if (!document.fullscreenElement) {
        stageRef.current.requestFullscreen();
      } else {
        document.exitFullscreen();
      }
    } catch {
      // ignore
    }
  };

  const handleStageKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    const tag = (e.target as HTMLElement | null)?.tagName;
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "BUTTON") return;
    if (e.code === "Space") {
      e.preventDefault();
      handleTogglePlay();
    } else if (e.code === "ArrowRight") {
      e.preventDefault();
      handleStepHighlight(1);
    } else if (e.code === "ArrowLeft") {
      e.preventDefault();
      handleStepHighlight(-1);
    }
  };

  const hasManualChanges = Object.keys(manualHighlights).length > 0;
  const visibleRows = panelTab === "playlist" ? highlights : allItems;
  const activePinCount = highlights.length;

  return (
    <div
      tabIndex={0}
      onKeyDown={handleStageKeyDown}
      className="flex-1 flex flex-col lg:flex-row min-h-0 min-w-0 overflow-hidden bg-transparent text-slate-800 dark:text-slate-100 focus:outline-none"
    >
      {/* Left/Center Cinema Highlight Theater */}
      <div className="flex-1 flex flex-col min-w-0 min-h-0 p-3 sm:p-5 gap-3 overflow-y-auto lg:overflow-hidden">
        {/* Top Action Bar */}
        <div className="flex flex-wrap items-center justify-between gap-2.5 shrink-0">
          <div className="flex items-center gap-3 min-w-0">
            <h1 className="text-lg sm:text-xl font-bold tracking-tight text-slate-900 dark:text-white truncate">
              Trình phát Video Highlight
            </h1>
            {highlights.length > 0 && (
              <span className="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-semibold bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border border-indigo-200/80 dark:border-indigo-700/60 tabular-nums shrink-0">
                <Sparkles className="w-3.5 h-3.5" />
                <span>
                  {highlights.length} đoạn • {formatTime(timing.totalHighlightDuration)}
                  {timing.savedPercent > 0 ? ` (Rút gọn ${timing.savedPercent}%)` : ""}
                </span>
              </span>
            )}
          </div>

          <div className="flex items-center gap-2">
            {isAnalyzing && (
              <span className="inline-flex items-center gap-1.5 px-2.5 py-1.5 rounded-xl text-xs font-semibold bg-amber-50 dark:bg-amber-950/50 text-amber-700 dark:text-amber-300 border border-amber-200 dark:border-amber-700/60 tabular-nums">
                <Sparkles className="w-3.5 h-3.5 animate-spin" />
                <span>
                  Đang phân tích {formatDisplayPercent(analysisProgress, analysisProgress >= 100)}%
                </span>
              </span>
            )}
            {onAnalyzeAI && !isAnalyzing && (
              <button
                type="button"
                onClick={onAnalyzeAI}
                className="px-3 py-1.5 rounded-xl text-xs font-semibold bg-indigo-600 hover:bg-indigo-700 text-white transition cursor-pointer inline-flex items-center gap-1.5 shadow-2xs"
              >
                <Sparkles className="w-3.5 h-3.5" />
                <span>{segments.length > 1 ? "Phân tích lại AI" : "Phân tích AI"}</span>
              </button>
            )}
            <button
              type="button"
              onClick={onSwitchToStudio}
              className="px-3 py-1.5 rounded-xl text-xs font-semibold bg-white/90 dark:bg-slate-800 hover:bg-white dark:hover:bg-slate-700 text-slate-700 dark:text-slate-200 border border-slate-200/90 dark:border-white/10 transition cursor-pointer inline-flex items-center gap-1.5"
            >
              <ArrowLeft className="w-3.5 h-3.5" />
              <span>Quay lại Studio</span>
            </button>
          </div>
        </div>

        {/* Main Cinema Stage */}
        <div
          ref={stageRef}
          className="flex-1 min-h-[240px] bg-slate-950 rounded-2xl overflow-hidden border border-slate-300/60 dark:border-white/15 relative flex items-center justify-center shadow-lg group"
        >
          {highlights.length === 0 ? (
            <div className="max-w-md px-6 text-center space-y-3 text-slate-300">
              <div className="w-12 h-12 mx-auto rounded-2xl bg-slate-900 border border-slate-800 flex items-center justify-center text-indigo-400">
                <Film className="w-6 h-6" />
              </div>
              <h2 className="text-base font-bold text-white">Chưa có đoạn Highlight nào được chọn</h2>
              <p className="text-xs text-slate-400 leading-relaxed">
                Hãy chạy Phân tích AI để hệ thống tự lọc các khoảnh khắc trọng tâm, hoặc mở tab{" "}
                <strong className="text-slate-200">Tất cả phân đoạn</strong> bên phải để ghim thủ công.
              </p>
              {allItems.length > 0 && (
                <button
                  type="button"
                  onClick={() => setPanelTab("all")}
                  className="px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold transition cursor-pointer"
                >
                  Chọn từ {allItems.length} phân đoạn
                </button>
              )}
            </div>
          ) : videoSrc ? (
            <div className="w-full h-full relative flex items-center justify-center bg-black">
              <video
                ref={videoRef}
                key={activeClip ? `hl_${activeClip.id}_${videoSrc}` : `hl_${videoSrc}`}
                src={videoSrc}
                onLoadedMetadata={handleLoadedMetadata}
                onTimeUpdate={handleTimeUpdate}
                onSeeked={handleSeeked}
                onEnded={handleEnded}
                onClick={handleTogglePlay}
                onError={handleVideoError}
                className="w-full h-full object-contain cursor-pointer"
                playsInline
              />

              {/* Top Overlay Badges */}
              {activeHighlight && (
                <div className="pointer-events-none absolute top-3 inset-x-3 flex items-start justify-between gap-2 z-20">
                  <div className="px-3 py-1.5 rounded-xl bg-slate-950/80 backdrop-blur-md border border-white/15 text-white max-w-[70%]">
                    <div className="text-xs font-bold truncate">
                      Highlight {activeHighlightIndex + 1}/{highlights.length} ·{" "}
                      {activeHighlight.segment.topic}
                    </div>
                    <div className="text-[11px] text-slate-300 tabular-nums">
                      {activeHighlight.segment.section} · {formatTime(activeHighlight.segment.start)} →{" "}
                      {formatTime(activeHighlight.segment.end)}
                    </div>
                  </div>

                  <div className="px-2.5 py-1 rounded-xl bg-emerald-950/80 backdrop-blur-md border border-emerald-400/30 text-emerald-200 text-xs font-semibold tabular-nums shrink-0">
                    {activeHighlight.score} điểm · {activeHighlight.reasons[0]}
                  </div>
                </div>
              )}

              {/* Live Subtitles Overlay */}
              {showSubtitles && activeSentence && (
                <div className="pointer-events-none absolute bottom-5 inset-x-4 flex justify-center z-20">
                  <div className="max-w-2xl px-4 py-2 rounded-xl bg-slate-950/85 backdrop-blur-md border border-white/15 text-white text-sm sm:text-base font-medium leading-relaxed text-center shadow-lg">
                    {activeSentence.text}
                  </div>
                </div>
              )}

              {/* Center Play / Replay Overlay */}
              {(!isPlaying || reelEnded) && !videoLoadError && (
                <button
                  type="button"
                  onClick={handleTogglePlay}
                  aria-label={reelEnded ? "Phát lại Highlight Reel" : "Phát Highlight Reel"}
                  className="absolute inset-0 flex flex-col items-center justify-center gap-2 bg-black/25 hover:bg-black/35 transition cursor-pointer z-10 group/play"
                >
                  <span className="w-16 h-16 rounded-full bg-indigo-600/95 text-white flex items-center justify-center shadow-xl group-hover/play:scale-105 transition-transform">
                    {reelEnded ? (
                      <RotateCcw className="w-7 h-7" />
                    ) : (
                      <Play className="w-7 h-7 fill-current ml-0.5" />
                    )}
                  </span>
                  {reelEnded && (
                    <span className="px-3 py-1 rounded-full bg-slate-950/85 border border-white/15 text-xs font-semibold text-white">
                      Đã phát hết Highlight Reel — Nhấn để xem lại
                    </span>
                  )}
                </button>
              )}

              {/* Unmute Prompt if Browser Blocked Autoplay Sound */}
              {needsUserUnmute && (
                <button
                  type="button"
                  onClick={handleUserUnmute}
                  className="absolute top-16 left-1/2 -translate-x-1/2 z-30 px-4 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white font-semibold text-xs shadow-xl flex items-center gap-2 border border-indigo-400 cursor-pointer"
                >
                  <Volume2 className="w-4 h-4" />
                  <span>Trình duyệt tạm tắt tiếng — Nhấn để bật âm thanh</span>
                </button>
              )}

              {/* Fallback Load Error Overlay */}
              {videoLoadError && (
                <div className="absolute inset-x-4 bottom-4 z-30 bg-slate-900/95 p-3.5 rounded-xl border border-slate-700 flex items-center justify-between gap-3">
                  <p className="text-xs text-slate-200">{videoLoadError}</p>
                  <button
                    type="button"
                    onClick={() => {
                      const fileName =
                        activeClip?.fileName || activeClip?.title || videoTitle || "Bai08_Ep_kieu_du_lieu.mp4";
                      const streamHash =
                        extractSha256FromStreamUrl(rawUrl) || extractSha256FromStreamUrl(videoSrc);
                      const hashPart = streamHash ? `&hash=${encodeURIComponent(streamHash)}` : "";
                      setVideoSrc(`/api/stream?file=${encodeURIComponent(fileName)}${hashPart}&t=${Date.now()}`);
                      setVideoLoadError(null);
                    }}
                    className="px-3 py-1.5 rounded-lg bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold shrink-0 cursor-pointer inline-flex items-center gap-1.5"
                  >
                    <RotateCcw className="w-3.5 h-3.5" />
                    <span>Thử lại</span>
                  </button>
                </div>
              )}
            </div>
          ) : (
            <div className="text-sm text-slate-400">
              {analysisStep || "Chưa có nguồn video khả dụng."}
            </div>
          )}
        </div>

        {/* Highlight Reel Scrubber, Transport & Synced Transcript Strip */}
        <div className="bg-white/90 dark:bg-slate-900/90 border border-slate-200/80 dark:border-white/10 rounded-2xl p-3 sm:p-4 space-y-3 shrink-0">
          {/* Segmented Reel Scrubber */}
          <div className="space-y-1.5">
            <div
              role="slider"
              tabIndex={0}
              aria-label="Thanh tiến độ Highlight Reel"
              aria-valuemin={0}
              aria-valuemax={Math.round(timing.totalHighlightDuration)}
              aria-valuenow={Math.round(reelCurrentTime)}
              onClick={handleScrubBarClick}
              className="relative h-6 flex items-center cursor-pointer group/scrub"
            >
              <div className="w-full h-2.5 rounded-full bg-slate-200 dark:bg-slate-800 overflow-hidden flex gap-0.5 p-0.5">
                {timing.entries.map((entry) => {
                  const pct =
                    timing.totalHighlightDuration > 0
                      ? (entry.duration / timing.totalHighlightDuration) * 100
                      : 0;
                  const isCurrent = activeHighlight?.segment.id === entry.item.segment.id;
                  const filledInEntry =
                    reelCurrentTime >= entry.reelEnd
                      ? 100
                      : reelCurrentTime <= entry.reelStart
                      ? 0
                      : ((reelCurrentTime - entry.reelStart) / Math.max(0.1, entry.duration)) * 100;

                  return (
                    <div
                      key={entry.item.segment.id}
                      style={{ width: `${pct}%` }}
                      title={`${entry.item.segment.topic} (${formatTime(entry.duration)})`}
                      className={`h-full rounded-full overflow-hidden transition-colors ${
                        isCurrent
                          ? "bg-indigo-200/80 dark:bg-indigo-900/70"
                          : "bg-slate-300/80 dark:bg-slate-700/80"
                      }`}
                    >
                      <div
                        className="h-full bg-indigo-600 dark:bg-indigo-400 transition-[width] duration-75"
                        style={{ width: `${filledInEntry}%` }}
                      />
                    </div>
                  );
                })}
              </div>
              {timing.totalHighlightDuration > 0 && (
                <div
                  style={{
                    left: `${Math.min(100, Math.max(0, (reelCurrentTime / timing.totalHighlightDuration) * 100))}%`,
                  }}
                  className="absolute top-1/2 -translate-y-1/2 -translate-x-1/2 w-3.5 h-3.5 rounded-full bg-indigo-600 dark:bg-indigo-400 ring-2 ring-white dark:ring-slate-900 shadow-sm pointer-events-none"
                />
              )}
            </div>

            {/* Transport Row */}
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-1.5 sm:gap-2">
                <button
                  type="button"
                  onClick={() => handleStepHighlight(-1)}
                  disabled={highlights.length <= 1 || activeHighlightIndex <= 0}
                  title="Highlight trước (Phím mũi tên trái)"
                  aria-label="Highlight trước"
                  className="p-2 rounded-xl border border-slate-200 dark:border-white/10 text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 disabled:opacity-40 disabled:cursor-not-allowed transition cursor-pointer"
                >
                  <SkipBack className="w-4 h-4" />
                </button>
                <button
                  type="button"
                  onClick={handleTogglePlay}
                  disabled={highlights.length === 0}
                  title={isPlaying ? "Tạm dừng (Space)" : "Phát tiếp (Space)"}
                  aria-label={isPlaying ? "Tạm dừng Highlight" : "Phát Highlight"}
                  className="px-3.5 py-2 rounded-xl bg-indigo-600 hover:bg-indigo-700 disabled:opacity-40 text-white text-xs font-semibold inline-flex items-center gap-1.5 transition cursor-pointer shadow-2xs"
                >
                  {isPlaying ? <Pause className="w-4 h-4" /> : <Play className="w-4 h-4 fill-current" />}
                  <span>{isPlaying ? "Tạm dừng" : reelEnded ? "Xem lại" : "Phát Highlight"}</span>
                </button>
                <button
                  type="button"
                  onClick={() => handleStepHighlight(1)}
                  disabled={highlights.length <= 1 || activeHighlightIndex >= highlights.length - 1}
                  title="Highlight kế tiếp (Phím mũi tên phải)"
                  aria-label="Highlight kế tiếp"
                  className="p-2 rounded-xl border border-slate-200 dark:border-white/10 text-slate-700 dark:text-slate-200 hover:bg-slate-100 dark:hover:bg-slate-800 disabled:opacity-40 disabled:cursor-not-allowed transition cursor-pointer"
                >
                  <SkipForward className="w-4 h-4" />
                </button>

                <div className="ml-1.5 text-xs font-mono tabular-nums text-slate-600 dark:text-slate-300">
                  <span className="font-bold text-slate-900 dark:text-white">
                    {formatTime(reelCurrentTime)}
                  </span>{" "}
                  / {formatTime(timing.totalHighlightDuration)}
                  <span className="hidden sm:inline text-slate-400 dark:text-slate-500 ml-2">
                    (Mốc gốc {formatTime(highlightTime)})
                  </span>
                </div>
              </div>

              {/* Right Controls */}
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => setShowSubtitles((prev) => !prev)}
                  aria-pressed={showSubtitles}
                  title={showSubtitles ? "Ẩn phụ đề" : "Hiện phụ đề"}
                  className={`px-2.5 py-1.5 rounded-xl border text-xs font-semibold inline-flex items-center gap-1.5 transition cursor-pointer ${
                    showSubtitles
                      ? "bg-indigo-50 dark:bg-indigo-950/60 border-indigo-200 dark:border-indigo-700/60 text-indigo-700 dark:text-indigo-300"
                      : "bg-transparent border-slate-200 dark:border-white/10 text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800"
                  }`}
                >
                  <Subtitles className="w-3.5 h-3.5" />
                  <span className="hidden sm:inline">Phụ đề</span>
                </button>

                <div className="inline-flex items-center rounded-xl border border-slate-200 dark:border-white/10 p-0.5 bg-slate-50 dark:bg-slate-800/70">
                  {SPEED_OPTIONS.map((rate) => (
                    <button
                      key={rate}
                      type="button"
                      onClick={() => setPlaybackRate(rate)}
                      className={`px-2 py-1 rounded-lg text-[11px] font-mono tabular-nums font-semibold transition cursor-pointer ${
                        playbackRate === rate
                          ? "bg-indigo-600 text-white"
                          : "text-slate-600 dark:text-slate-300 hover:text-slate-900 dark:hover:text-white"
                      }`}
                    >
                      {rate}x
                    </button>
                  ))}
                </div>

                <button
                  type="button"
                  onClick={() => setIsMuted((m) => !m)}
                  aria-label={isMuted ? "Bật âm thanh" : "Tắt tiếng"}
                  title={isMuted ? "Bật âm thanh" : "Tắt tiếng"}
                  className="p-2 rounded-xl border border-slate-200 dark:border-white/10 text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition cursor-pointer"
                >
                  {isMuted ? (
                    <VolumeX className="w-4 h-4 text-rose-500" />
                  ) : (
                    <Volume2 className="w-4 h-4" />
                  )}
                </button>

                <button
                  type="button"
                  onClick={toggleFullscreen}
                  aria-label="Toàn màn hình"
                  title="Toàn màn hình"
                  className="p-2 rounded-xl border border-slate-200 dark:border-white/10 text-slate-600 dark:text-slate-300 hover:bg-slate-100 dark:hover:bg-slate-800 transition cursor-pointer"
                >
                  <Maximize2 className="w-4 h-4" />
                </button>
              </div>
            </div>
          </div>

          {/* Synchronized Spoken Line Readout */}
          <div className="pt-2 border-t border-slate-200/70 dark:border-white/10 flex items-center justify-between gap-3 text-xs">
            <div className="min-w-0 flex-1">
              <span className="font-semibold text-indigo-600 dark:text-indigo-400 mr-2">
                Lời thoại đang phát:
              </span>
              <span className="text-slate-700 dark:text-slate-200">
                {activeSentence
                  ? activeSentence.text
                  : activeHighlight?.sentences[0]?.text ||
                    "Nhấn Phát Highlight để nghe và theo dõi lời thoại đồng bộ."}
              </span>
            </div>
            {activeHighlight && onOpenSegmentInStudio && (
              <button
                type="button"
                onClick={() => onOpenSegmentInStudio(activeHighlight.segment)}
                className="text-xs font-semibold text-indigo-600 dark:text-indigo-400 hover:underline shrink-0 cursor-pointer"
              >
                Mở đoạn này ở Studio
              </button>
            )}
          </div>
        </div>
      </div>

      {/* Right Highlight Playlist & Manual Pin Panel */}
      <aside className="w-full lg:w-[370px] xl:w-[400px] border-t lg:border-t-0 lg:border-l border-slate-200/80 dark:border-white/10 bg-white/80 dark:bg-slate-900/85 backdrop-blur-md flex flex-col min-h-0 shrink-0">
        <div className="p-3.5 border-b border-slate-200/80 dark:border-white/10 space-y-2.5 shrink-0">
          <div className="flex items-center justify-between gap-2">
            <h2 className="text-sm font-bold text-slate-900 dark:text-white">
              Danh sách Highlight
            </h2>
            {hasManualChanges && (
              <button
                type="button"
                onClick={onResetManualHighlights}
                className="text-[11px] font-semibold text-indigo-600 dark:text-indigo-400 hover:underline inline-flex items-center gap-1 cursor-pointer"
              >
                <SlidersHorizontal className="w-3 h-3" />
                <span>Chọn lại tự động</span>
              </button>
            )}
          </div>

          <div className="grid grid-cols-2 gap-1.5 p-1 rounded-xl bg-slate-100 dark:bg-slate-800/80">
            <button
              type="button"
              onClick={() => setPanelTab("playlist")}
              className={`py-1.5 px-2.5 rounded-lg text-xs font-semibold transition cursor-pointer ${
                panelTab === "playlist"
                  ? "bg-white dark:bg-slate-900 text-indigo-700 dark:text-indigo-300 shadow-2xs"
                  : "text-slate-600 dark:text-slate-300 hover:text-slate-900 dark:hover:text-white"
              }`}
            >
              Đang phát ({activePinCount})
            </button>
            <button
              type="button"
              onClick={() => setPanelTab("all")}
              className={`py-1.5 px-2.5 rounded-lg text-xs font-semibold transition cursor-pointer ${
                panelTab === "all"
                  ? "bg-white dark:bg-slate-900 text-indigo-700 dark:text-indigo-300 shadow-2xs"
                  : "text-slate-600 dark:text-slate-300 hover:text-slate-900 dark:hover:text-white"
              }`}
            >
              Tất cả đoạn ({allItems.length})
            </button>
          </div>
        </div>

        {/* List Body */}
        <div className="flex-1 overflow-y-auto p-3 space-y-2">
          {visibleRows.length === 0 ? (
            <div className="py-10 text-center text-xs text-slate-500 dark:text-slate-400">
              Không có phân đoạn nào trong mục này.
            </div>
          ) : (
            visibleRows.map((item) => {
              const isSelected = activeHighlight?.segment.id === item.segment.id;
              const playlistOrder = highlights.findIndex(
                (h) => h.segment.id === item.segment.id
              );
              const segDur = Math.max(0, item.segment.end - item.segment.start);

              return (
                <div
                  key={item.segment.id}
                  className={`rounded-xl border p-3 transition ${
                    isSelected
                      ? "bg-indigo-50/90 dark:bg-indigo-950/50 border-indigo-400 dark:border-indigo-500"
                      : item.isHighlight
                      ? "bg-white dark:bg-slate-900/70 border-slate-200 dark:border-white/10 hover:border-indigo-300 dark:hover:border-indigo-700"
                      : "bg-slate-50/70 dark:bg-slate-900/35 border-slate-200/70 dark:border-white/5 opacity-80 hover:opacity-100"
                  }`}
                >
                  <div className="flex items-start justify-between gap-2">
                    <button
                      type="button"
                      onClick={() => {
                        if (!item.isHighlight) {
                          onToggleHighlight(item.segment.id, true);
                        }
                        jumpToTimelineTime(item.segment.start, true);
                      }}
                      className="flex-1 min-w-0 text-left cursor-pointer"
                    >
                      <div className="flex items-center gap-1.5 mb-1 flex-wrap">
                        {item.isHighlight && playlistOrder >= 0 ? (
                          <span className="px-1.5 py-0.5 rounded-md bg-indigo-600 text-white text-[10px] font-bold tabular-nums">
                            #{playlistOrder + 1}
                          </span>
                        ) : (
                          <span className="px-1.5 py-0.5 rounded-md bg-slate-200 dark:bg-slate-800 text-slate-600 dark:text-slate-300 text-[10px] font-semibold">
                            Đoạn {item.segment.topic_no}
                          </span>
                        )}
                        <span className="px-1.5 py-0.5 rounded-md bg-emerald-50 dark:bg-emerald-950/60 text-emerald-700 dark:text-emerald-300 border border-emerald-200/70 dark:border-emerald-800/60 text-[10px] font-semibold tabular-nums">
                          {item.score}đ
                        </span>
                        <span className="text-[11px] text-slate-500 dark:text-slate-400 truncate">
                          {item.reasons[0]}
                        </span>
                      </div>

                      <div className="text-xs font-bold text-slate-900 dark:text-white line-clamp-2">
                        {item.segment.topic}
                      </div>

                      <div className="mt-1 flex items-center gap-2 text-[11px] text-slate-500 dark:text-slate-400 font-mono tabular-nums">
                        <span className="inline-flex items-center gap-1">
                          <Clock className="w-3 h-3" />
                          {formatTime(item.segment.start)} – {formatTime(item.segment.end)}
                        </span>
                        <span>({formatTime(segDur)})</span>
                      </div>
                    </button>

                    <button
                      type="button"
                      onClick={() => onToggleHighlight(item.segment.id, !item.isHighlight)}
                      title={
                        item.isHighlight
                          ? "Bỏ đoạn này khỏi Highlight"
                          : "Ghim đoạn này vào Highlight"
                      }
                      aria-label={
                        item.isHighlight
                          ? `Bỏ ${item.segment.topic} khỏi Highlight`
                          : `Ghim ${item.segment.topic} vào Highlight`
                      }
                      className={`p-2 rounded-lg border text-xs transition cursor-pointer shrink-0 ${
                        item.isHighlight
                          ? "bg-amber-50 dark:bg-amber-950/40 border-amber-200 dark:border-amber-700/60 text-amber-700 dark:text-amber-300 hover:bg-amber-100"
                          : "bg-white dark:bg-slate-800 border-slate-200 dark:border-white/10 text-slate-500 dark:text-slate-400 hover:text-indigo-600 dark:hover:text-indigo-300"
                      }`}
                    >
                      {item.isHighlight ? (
                        <PinOff className="w-3.5 h-3.5" />
                      ) : (
                        <Pin className="w-3.5 h-3.5" />
                      )}
                    </button>
                  </div>

                  {/* Interactive Transcript Sentences Inside Active Highlight */}
                  {isSelected && item.sentences.length > 0 && (
                    <div className="mt-2.5 pt-2.5 border-t border-indigo-200/70 dark:border-indigo-800/50 space-y-1 max-h-40 overflow-y-auto pr-1">
                      {item.sentences.map((s) => {
                        const isCurrentSent = activeSentence?.id === s.id;
                        return (
                          <button
                            key={s.id}
                            type="button"
                            onClick={() => jumpToTimelineTime(s.start, true)}
                            className={`w-full text-left px-2 py-1 rounded-lg text-[11px] leading-snug transition cursor-pointer flex items-start gap-1.5 ${
                              isCurrentSent
                                ? "bg-indigo-600 text-white font-semibold"
                                : "text-slate-600 dark:text-slate-300 hover:bg-indigo-100/70 dark:hover:bg-indigo-900/40"
                            }`}
                          >
                            <span className="font-mono tabular-nums opacity-75 shrink-0">
                              {formatTime(s.start)}
                            </span>
                            <span>{s.text}</span>
                          </button>
                        );
                      })}
                    </div>
                  )}
                </div>
              );
            })
          )}
        </div>
      </aside>
    </div>
  );
};
