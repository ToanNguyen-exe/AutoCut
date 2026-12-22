import type { SegmentsData, Segment, TranscriptData, VideoHighlight } from "@/types";
import { API_BASE, BACKEND_ORIGIN, apiFetch, getAccessToken, requestAuthTicket } from "./http.ts";
import type { SubtitleFormat, SubtitleStyle } from "./subtitles.ts";

export { API_BASE, BACKEND_ORIGIN };

export interface ApiResponse<T> {
  data?: T;
  error?: string;
  source: "api" | "fallback";
  status?: number;
}

// Dữ liệu fallback nếu backend chưa khởi động
export const FALLBACK_SEGMENTS: SegmentsData = {
  video: "Bai05_VongLap.mp4",
  lesson: "Bai05_VongLap",
  mode: "demo",
  reviewed: false,
  segments: [
    {
      id: "seg01",
      section_no: 1,
      section: "Lý thuyết",
      topic_no: 1,
      topic: "Vòng lặp for",
      slug: "for",
      start_id: "S0001",
      end_id: "S0040",
      start: 0.0,
      end: 350.2,
      parts: [
        {
          part: 1,
          start: 0.0,
          end: 350.2,
          file: "01_LyThuyet/01_for.mp4",
        },
      ],
    },
    {
      id: "seg02",
      section_no: 1,
      section: "Lý thuyết",
      topic_no: 2,
      topic: "Vòng lặp while",
      slug: "while",
      start_id: "S0041",
      end_id: "S0095",
      start: 350.2,
      end: 710.0,
      parts: [
        {
          part: 1,
          start: 350.2,
          end: 710.0,
          file: "01_LyThuyet/02_while.mp4",
        },
      ],
    },
    {
      id: "seg03",
      section_no: 1,
      section: "Lý thuyết",
      topic_no: 3,
      topic: "Vòng lặp do...while",
      slug: "do-while",
      start_id: "S0096",
      end_id: "S0210",
      start: 710.0,
      end: 1450.5,
      parts: [
        {
          part: 1,
          start: 710.0,
          end: 1080.0,
          file: "01_LyThuyet/03_do-while_Phan1.mp4",
        },
        {
          part: 2,
          start: 1080.0,
          end: 1450.5,
          file: "01_LyThuyet/03_do-while_Phan2.mp4",
        },
      ],
    },
    {
      id: "seg04",
      section_no: 2,
      section: "Thực hành ví dụ",
      topic_no: 1,
      topic: "Tính tổng 1 đến N",
      slug: "tinh-tong-1-den-n",
      start_id: "S0211",
      end_id: "S0280",
      start: 1450.5,
      end: 1820.0,
      parts: [
        {
          part: 1,
          start: 1450.5,
          end: 1820.0,
          file: "02_ThucHanhViDu/01_tinh-tong-1-den-n.mp4",
        },
      ],
    },
  ],
};

/**
 * Lấy dữ liệu segments mẫu từ Backend Spring Boot (GET /api/video/mock-segments)
 */
export async function fetchMockSegments(): Promise<ApiResponse<SegmentsData>> {
  try {
    const res = await apiFetch(`${API_BASE}/mock-segments`, {
      method: "GET",
      headers: { "Content-Type": "application/json" },
      cache: "no-store",
    });
    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }
    const data: SegmentsData = await res.json();
    return { data, source: "api" };
  } catch (err) {
    const message = err instanceof Error ? err.message : "Không kết nối được Backend";
    return { data: FALLBACK_SEGMENTS, error: message, source: "fallback" };
  }
}

/**
 * Lấy transcript mẫu từ Backend (GET /api/video/mock-transcript)
 */
export async function fetchMockTranscript(): Promise<ApiResponse<TranscriptData>> {
  try {
    const res = await apiFetch(`${API_BASE}/mock-transcript`, {
      method: "GET",
      headers: { "Content-Type": "application/json" },
      cache: "no-store",
    });
    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }
    const data: TranscriptData = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Lỗi nạp transcript",
      source: "fallback",
    };
  }
}

export interface CacheResponse {
  cached: boolean;
  transcript?: TranscriptData;
}

/**
 * Kiểm tra trạng thái cache cho mã băm video (GET /api/video/cache/{hash} - P04)
 */
export async function checkCache(hash: string): Promise<ApiResponse<CacheResponse>> {
  try {
    const res = await apiFetch(`${API_BASE}/cache/${encodeURIComponent(hash)}`, {
      method: "GET",
      headers: { "Content-Type": "application/json" },
      cache: "no-store",
    });
    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }
    const data: CacheResponse = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      data: { cached: false },
      error: err instanceof Error ? err.message : "Lỗi kiểm tra cache",
      source: "fallback",
    };
  }
}

/**
 * Lấy cấu hình runtime từ config.yaml của Backend (GET /api/video/config)
 */
export async function fetchConfig(): Promise<ApiResponse<Record<string, unknown>>> {
  try {
    const res = await apiFetch(`${API_BASE}/config`, {
      method: "GET",
      headers: { "Content-Type": "application/json" },
      cache: "no-store",
    });
    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }
    const data: Record<string, unknown> = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Backend chưa chạy",
      source: "fallback",
    };
  }
}

export interface VideoPeaksResponse {
  lesson?: string;
  sampleRate?: number;
  peaksPerSecond?: number;
  duration?: number;
  peaks: number[];
}

/**
 * Lấy dữ liệu sóng âm thật (peaks.json) từ Backend (GET /api/video/peaks)
 */
export async function fetchVideoPeaks(
  lesson: string,
  user = "admin",
  videoName?: string
): Promise<ApiResponse<VideoPeaksResponse>> {
  try {
    const params = new URLSearchParams({ lesson, user });
    if (videoName && videoName.trim()) {
      params.set("video", videoName.trim());
    }
    const res = await apiFetch(`${API_BASE}/peaks?${params.toString()}`, {
      method: "GET",
      cache: "no-store",
    });
    if (res.status === 401 || res.status === 403) {
      // F02: /peaks chỉ trả dữ liệu của chính chủ. Chưa đăng nhập thì báo rõ,
      // không im lặng trả mảng rỗng khiến thanh sóng âm trông như "không có tiếng".
      const body = (await res.json().catch(() => ({}))) as {
        error?: { message?: string };
      };
      return {
        error: body.error?.message || "Cần đăng nhập để xem sóng âm.",
        source: "api",
        status: res.status,
      };
    }
    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }
    const data: VideoPeaksResponse = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể tải dữ liệu sóng âm",
      source: "fallback",
    };
  }
}

export interface RenderedClipItem {
  file: string;
  sizeBytes: number;
  executionMs: number;
  path: string;
  subtitleFile?: string;
  subtitlePath?: string;
}

export interface RenderWarningItem {
  code: string;
  message: string;
}

export interface RenderResponse {
  success: boolean;
  status?: string;
  message: string;
  savedPlan?: string;
  totalRendered?: number;
  renderedFiles?: RenderedClipItem[];
  outputDirectory?: string;
  lesson?: string;
  engine?: string;
  warnings?: RenderWarningItem[];
}

/**
 * Tải phụ đề SRT hoặc VTT cho toàn bộ video gốc từ Backend (GET /api/v1/videos/{videoId}/subtitles).
 * Dùng apiFetch để gửi kèm JWT header (thẻ <track> không gửi được Authorization header).
 */
export async function fetchVideoSubtitles(
  videoId: number | string,
  format: SubtitleFormat = "vtt"
): Promise<ApiResponse<string>> {
  try {
    const res = await apiFetch(
      `${BACKEND_ORIGIN}/api/v1/videos/${encodeURIComponent(String(videoId))}/subtitles?format=${encodeURIComponent(format)}`,
      {
        method: "GET",
        cache: "no-store",
      }
    );
    if (!res.ok) {
      return {
        error: `HTTP ${res.status}`,
        source: "api",
        status: res.status,
      };
    }
    const text = await res.text();
    return { data: text, source: "api", status: res.status };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể tải phụ đề từ máy chủ",
      source: "fallback",
    };
  }
}

/**
 * Tải phụ đề SRT hoặc VTT theo phân đoạn clip (GET /api/v1/topics/{topicId}/subtitles).
 */
export async function fetchTopicSubtitles(
  topicId: number | string,
  format: SubtitleFormat = "srt",
  part = 1
): Promise<ApiResponse<string>> {
  try {
    const res = await apiFetch(
      `${BACKEND_ORIGIN}/api/v1/topics/${encodeURIComponent(String(topicId))}/subtitles?format=${encodeURIComponent(format)}&part=${encodeURIComponent(String(part))}`,
      {
        method: "GET",
        cache: "no-store",
      }
    );
    if (!res.ok) {
      return {
        error: `HTTP ${res.status}`,
        source: "api",
        status: res.status,
      };
    }
    const text = await res.text();
    return { data: text, source: "api", status: res.status };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể tải phụ đề clip",
      source: "fallback",
    };
  }
}

export function normalizeClipPath(filePath: string, lesson?: string): string {
  if (!filePath) return "";
  // Chuẩn hóa đường dẫn: đổi tất cả \ thành /
  let clean = filePath.replace(/\\/g, "/");

  // Nếu là đường dẫn tuyệt đối chứa output/, chỉ lấy phần sau output/
  const outputIdx = clean.toLowerCase().indexOf("/output/");
  if (outputIdx !== -1) {
    clean = clean.substring(outputIdx + "/output/".length);
  } else if (clean.toLowerCase().startsWith("output/")) {
    clean = clean.substring("output/".length);
  } else if (lesson && !clean.includes("/") && !clean.startsWith(lesson)) {
    // Nếu chỉ có tên file đơn thuần (e.g. 01_intro.mp4), ghép thêm lesson
    clean = `${lesson}/${clean}`;
  }

  return clean;
}

/**
 * Lấy URL tải về 1 clip MP4 cụ thể từ Backend
 */
export function getDownloadClipUrl(filePath: string, lesson?: string, ticket?: string): string {
  const clean = normalizeClipPath(filePath, lesson);
  if (!clean) return "";
  const ticketParam = ticket ? `&ticket=${encodeURIComponent(ticket)}` : "";
  return `${API_BASE}/download-clip?path=${encodeURIComponent(clean)}${ticketParam}`;
}

/**
 * Lấy URL tải về toàn bộ các clip đã cắt dưới dạng file nén ZIP
 */
export function getDownloadZipUrl(lesson: string, user?: string, ticket?: string): string {
  const cleanLesson = (lesson || "clips").trim();
  const userParam = user ? `&user=${encodeURIComponent(user)}` : "";
  const ticketParam = ticket ? `&ticket=${encodeURIComponent(ticket)}` : "";
  return `${API_BASE}/download-zip?lesson=${encodeURIComponent(cleanLesson)}${userParam}${ticketParam}`;
}

export function buildVideoSegmentsUrl(videoId: number | string): string {
  return `${API_BASE}/${videoId}/segments`;
}

export async function resolveProtectedDownloadClipUrl(
  filePath: string,
  lesson?: string
): Promise<string> {
  const clean = normalizeClipPath(filePath, lesson);
  if (!clean) return "";
  const ticket = await requestAuthTicket("DOWNLOAD", clean);
  if (!ticket) return "";
  return getDownloadClipUrl(filePath, lesson, ticket);
}

/**
 * URL xem trước clip ngay trong trình duyệt (Content-Disposition: inline) — dùng cho
 * kết quả gộp clip: người dùng xem được độ dài/nội dung trước, tải về chỉ khi họ muốn.
 */
export function getPreviewClipUrl(filePath: string, lesson?: string, ticket?: string): string {
  const clean = normalizeClipPath(filePath, lesson);
  if (!clean) return "";
  const ticketParam = ticket ? `&ticket=${encodeURIComponent(ticket)}` : "";
  return `${API_BASE}/download-clip?path=${encodeURIComponent(clean)}&inline=1${ticketParam}`;
}

/**
 * Dọn thư mục clip đã xuất sau khi người dùng đóng bảng kết quả.
 * Clip chỉ cần tồn tại trong lúc xem trước/tải về — không để rác tích tụ trong `output/`.
 * Không ném lỗi: dọn dẹp thất bại không được làm hỏng trải nghiệm đóng bảng.
 */
export async function deleteExportDirectory(dirPath: string): Promise<boolean> {
  if (!dirPath || !dirPath.trim()) return false;
  try {
    const res = await apiFetch(`${API_BASE}/export-dir?path=${encodeURIComponent(dirPath.trim())}`, {
      method: "DELETE",
    });
    return res.ok;
  } catch {
    return false;
  }
}

export async function resolveProtectedPreviewClipUrl(
  filePath: string,
  lesson?: string
): Promise<string> {
  const clean = normalizeClipPath(filePath, lesson);
  if (!clean) return "";
  const ticket = await requestAuthTicket("DOWNLOAD", clean);
  if (!ticket) return "";
  return getPreviewClipUrl(filePath, lesson, ticket);
}

export async function resolveProtectedDownloadZipUrl(
  lesson: string,
  user?: string
): Promise<string> {
  const cleanLesson = (lesson || "clips").trim();
  const ticket = await requestAuthTicket("DOWNLOAD", cleanLesson);
  if (!ticket) return "";
  return getDownloadZipUrl(cleanLesson, user, ticket);
}

export function getDownloadSelectedZipUrl(
  lesson: string,
  paths: string[],
  user?: string,
  ticket?: string
): string {
  const cleanLesson = (lesson || "clips").trim();
  const baseUrl = getDownloadZipUrl(cleanLesson, user, ticket);
  const pathParams = (paths || [])
    .map((p) => normalizeClipPath(p, cleanLesson))
    .filter(Boolean)
    .map((cleanPath) => `&paths=${encodeURIComponent(cleanPath)}`)
    .join("");
  return `${baseUrl}${pathParams}`;
}

export async function resolveProtectedDownloadSelectedZipUrl(
  lesson: string,
  paths: string[],
  user?: string
): Promise<string> {
  const cleanLesson = (lesson || "clips").trim();
  const ticket = await requestAuthTicket("DOWNLOAD", cleanLesson);
  if (!ticket) return "";
  return getDownloadSelectedZipUrl(cleanLesson, paths, user, ticket);
}

export async function resolveProtectedStreamUrl(
  url: string,
  forceRefresh = false
): Promise<string> {
  if (!url || !url.includes("/api/video/stream/")) {
    return url;
  }
  if (!forceRefresh && url.includes("ticket=")) {
    return url;
  }
  const match = url.match(/\/api\/video\/stream\/([a-fA-F0-9]{64})/);
  if (!match) return url;
  const hash = match[1];
  const ticket = await requestAuthTicket("STREAM", hash);
  if (!ticket) return url;

  const baseUrl = url
    .replace(/([?&])ticket=[^&]*&?/g, "$1")
    .replace(/[?&]$/, "");
  const sep = baseUrl.includes("?") ? "&" : "?";
  return `${baseUrl}${sep}ticket=${encodeURIComponent(ticket)}`;
}

/**
 * Kích hoạt tải tệp trực tiếp an toàn trên trình duyệt chuẩn HTML5 (tránh bị popup blocker chặn)
 */
export function triggerBrowserDownload(url: string, filename?: string): void {
  if (typeof window === "undefined" || !url) return;
  const link = document.createElement("a");
  link.href = url;
  if (filename) {
    link.download = filename;
  }
  link.target = "_blank";
  link.rel = "noopener noreferrer";
  document.body.appendChild(link);
  link.click();
  setTimeout(() => {
    if (document.body.contains(link)) {
      document.body.removeChild(link);
    }
  }, 300);
}

/**
 * Gửi kế hoạch phân đoạn đã duyệt lên Backend để thực hiện cắt video (POST /api/video/render - B10)
 */
export type RenderSegmentsRequest = SegmentsData & {
  videoHash?: string;
  videoUrl?: string;
  user?: string;
  autoConcat?: boolean;
  burnSubtitles?: boolean;
  subtitleStyle?: SubtitleStyle;
  exportSoftSubtitles?: boolean;
  transcript?: TranscriptData;
  segments: Array<Segment & { videoName?: string; videoUrl?: string; videoHash?: string }>;
};

const EXPORT_POLL_INTERVAL_MS = 1500;

async function resolveAsyncExportResult<T>(initialJson: unknown): Promise<T> {
  const payload = initialJson as { status?: string; jobId?: string } | null;
  if (!payload || payload.status !== "PROCESSING" || !payload.jobId) {
    return initialJson as T;
  }

  const jobId = payload.jobId;
  while (true) {
    await new Promise((resolve) => setTimeout(resolve, EXPORT_POLL_INTERVAL_MS));
    const statusRes = await apiFetch(`${API_BASE}/export-status/${encodeURIComponent(jobId)}`, {
      method: "GET",
    });
    if (!statusRes.ok) {
      throw new Error(`Lỗi kiểm tra tiến trình export (HTTP ${statusRes.status})`);
    }
    const statusJson = (await statusRes.json()) as {
      status?: string;
      result?: T;
      error?: string;
    };
    if (statusJson.status === "COMPLETED") {
      return (statusJson.result ?? {}) as T;
    }
    if (statusJson.status === "ERROR") {
      throw new Error(statusJson.error || "Export video thất bại");
    }
  }
}

export async function submitRenderSegments(
  segmentsData: RenderSegmentsRequest
): Promise<RenderResponse> {
  try {
    const res = await apiFetch(`${API_BASE}/render`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ...segmentsData, async: true }),
    });

    if (!res.ok) {
      let errorMsg = `HTTP ${res.status}: ${res.statusText}`;
      const rawText = await res.text().catch(() => "");
      if (rawText) {
        try {
          const errJson = JSON.parse(rawText) as {
            error?: string | { message?: string };
            message?: string;
          };
          if (typeof errJson.error === "string" && errJson.error.trim()) {
            errorMsg = errJson.error;
          } else if (
            errJson.error &&
            typeof errJson.error === "object" &&
            typeof errJson.error.message === "string"
          ) {
            errorMsg = errJson.error.message;
          } else if (typeof errJson.message === "string" && errJson.message.trim()) {
            errorMsg = errJson.message;
          } else {
            errorMsg = rawText;
          }
        } catch {
          errorMsg = rawText;
        }
      }
      throw new Error(errorMsg);
    }

    const rawJson = await res.json();
    const json = await resolveAsyncExportResult<{
      status?: string;
      message?: string;
      savedPlan?: string;
      totalRendered?: number;
      renderedFiles?: RenderedClipItem[];
      outputDirectory?: string;
      lesson?: string;
      engine?: string;
      warnings?: RenderWarningItem[];
    }>(rawJson);

    return {
      success: true,
      status: json.status,
      message: json.message || "Đã hoàn thành cắt phân đoạn video.",
      savedPlan: json.savedPlan,
      totalRendered: json.totalRendered,
      renderedFiles: json.renderedFiles,
      outputDirectory: json.outputDirectory,
      lesson: json.lesson,
      engine: json.engine,
      warnings: json.warnings,
    };
  } catch (err) {
    return {
      success: false,
      message: err instanceof Error ? err.message : "Lỗi khi gửi yêu cầu render",
    };
  }
}

export interface UploadVideoResponse {
  status: string;
  videoId?: number;
  video_id?: number;
  file_name: string;
  file_size: number;
  sha256: string;
  cloud_url: string;
  duration?: number;
  transcript_file?: string;
  transcript?: TranscriptData;
  segmentsData?: SegmentsData;
  message?: string;
}

/**
 * Đọc câu lỗi người đọc hiểu từ phản hồi backend.
 *
 * Backend trả `{ status, error, message }`: `error` là mã máy đọc
 * (AI_KEY_NOT_CONFIGURED, AI_PIPELINE_FAILED, ...), `message` mới là câu nói rõ
 * việc cần làm. Trước đây chỗ gọi chỉ đọc `error` nên hộp thoại hiện đúng một
 * dòng mã lỗi, còn phụ đề bên dưới bảo "kiểm tra kết nối hoặc file nguồn" —
 * sai bệnh khi nguyên nhân là chưa cấu hình khoá AI.
 */
export async function readErrorMessage(res: Response, fallback: string): Promise<string> {
  try {
    const payload = (await res.json()) as {
      error?: string | { code?: string; message?: string };
      message?: string;
    };
    if (typeof payload?.message === "string" && payload.message.trim()) {
      return payload.message;
    }
    if (typeof payload?.error === "object" && payload?.error?.message) {
      return payload.error.message;
    }
    if (typeof payload?.error === "string" && payload.error.trim()) {
      return payload.error;
    }
  } catch {
    const text = await res.text().catch(() => "");
    if (text.trim()) {
      return text;
    }
  }
  return fallback;
}

/**
 * Tải file video lên Backend Spring Boot (POST /api/video/upload-sample)
 * Tự động tính SHA-256, đẩy lên Cloudflare R2 (hoặc lưu local fallback),
 * và lưu bản ghi vào Database.
 */
export async function uploadVideoFile(
  file: File
): Promise<ApiResponse<UploadVideoResponse>> {
  try {
    const formData = new FormData();
    formData.append("file", file);

    const res = await apiFetch(`${API_BASE}/upload-sample`, {
      method: "POST",
      body: formData,
    });

    if (!res.ok) {
      const errorMsg = await readErrorMessage(res, `HTTP ${res.status}: ${res.statusText}`);
      throw new Error(errorMsg);
    }

    const data: UploadVideoResponse = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Lỗi upload video lên server",
      source: "fallback",
    };
  }
}

export interface BackendVideoItem {
  id?: number;
  fileName: string;
  sha256Hash: string;
  status?: string;
  fileSize?: number;
  duration?: number;
  r2Key?: string;
  cloudUrl?: string;
  createdAt?: string;
  updatedAt?: string;
}

/**
 * Lấy danh sách video đã lưu trữ từ Database qua Backend (GET /api/video/list)
 */
export async function fetchBackendVideos(): Promise<ApiResponse<BackendVideoItem[]>> {
  try {
    const res = await apiFetch(`${API_BASE}/list`, {
      method: "GET",
      headers: { "Content-Type": "application/json" },
      cache: "no-store",
    });

    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }

    const data: BackendVideoItem[] = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể lấy danh sách video từ server",
      source: "fallback",
    };
  }
}

export interface AnalyzeResponse {
  status: string;
  mode: string;
  segmentsData: SegmentsData;
  transcript: TranscriptData;
}

/**
 * Gọi AI Phân tích Video & Semantic Segmentation từ Backend (POST /api/video/analyze)
 */
export async function analyzeVideoBackend(payload: {
  videoName: string;
  lesson: string;
  hash?: string;
  duration: number;
  force?: boolean;
  url?: string;
  progressId?: string;
}): Promise<ApiResponse<AnalyzeResponse>> {
  try {
    const requestBody: {
      videoName: string;
      lesson: string;
      duration: number;
      force: boolean;
      hash?: string;
      url?: string;
      progressId?: string;
    } = {
      videoName: payload.videoName,
      lesson: payload.lesson,
      duration: payload.duration,
      force: payload.force === true,
    };
    if (payload.hash) {
      requestBody.hash = payload.hash;
    }
    if (payload.url) {
      requestBody.url = payload.url;
    }
    if (payload.progressId) {
      requestBody.progressId = payload.progressId;
    }

    const res = await apiFetch(`${API_BASE}/analyze`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(requestBody),
    });

    if (!res.ok) {
      const errorMsg = await readErrorMessage(res, `HTTP ${res.status}: ${res.statusText}`);
      return {
        error: errorMsg,
        source: "fallback",
        status: res.status,
      };
    }

    const data: AnalyzeResponse = await res.json();
    return { data, source: "api", status: res.status };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Lỗi khi gọi AI phân tích trên backend",
      source: "fallback",
    };
  }
}

export interface AnalyzeWithAutoSyncOptions {
  videoName: string;
  lesson: string;
  duration: number;
  hash?: string;
  force?: boolean;
  url?: string;
  progressId?: string;
  createProgressId?: () => string;
  onProgressSession?: (progressId: string) => void;
  getLocalBlob?: () => Promise<Blob | null>;
  analyzeFn?: typeof analyzeVideoBackend;
  uploadFn?: typeof uploadVideoFile;
}

export interface AnalyzeWithAutoSyncResult {
  response: ApiResponse<AnalyzeResponse>;
  syncedHash?: string;
  syncedUrl?: string;
}

function isMissingBackendMediaError(res: ApiResponse<AnalyzeResponse>): boolean {
  if (res.source === "api") return false;
  const err = (res.error || "").toLowerCase();
  return (
    res.status === 502 ||
    err.includes("empty_transcript") ||
    err.includes("uploads/")
  );
}

/**
 * Gọi /api/video/analyze; nếu Backend thiếu tệp vật lý trong uploads/ nhưng trình duyệt
 * còn giữ video trong IndexedDB, tự động đồng bộ qua /api/video/upload-sample rồi thử lại 1 lần
 * (kèm xoay sang `progressId` mới và kích hoạt lại kênh SSE cho lượt thử lại).
 */
export async function analyzeVideoWithAutoSync(
  options: AnalyzeWithAutoSyncOptions
): Promise<AnalyzeWithAutoSyncResult> {
  const analyzeFn = options.analyzeFn ?? analyzeVideoBackend;
  const uploadFn = options.uploadFn ?? uploadVideoFile;
  const serverUrl =
    options.url && !options.url.startsWith("blob:") ? options.url : undefined;

  const firstProgressId = options.progressId ?? options.createProgressId?.();
  const firstPromise = analyzeFn({
    videoName: options.videoName,
    lesson: options.lesson,
    duration: options.duration,
    hash: options.hash,
    force: options.force,
    url: serverUrl,
    progressId: firstProgressId,
  });
  if (firstProgressId) {
    options.onProgressSession?.(firstProgressId);
  }
  const firstRes = await firstPromise;

  if (
    firstRes.source === "api" &&
    firstRes.data?.status === "SUCCESS" &&
    (firstRes.data.segmentsData?.segments?.length ?? 0) > 0
  ) {
    return {
      response: firstRes,
      syncedHash: options.hash,
      syncedUrl: options.url,
    };
  }

  if (isMissingBackendMediaError(firstRes) && options.getLocalBlob) {
    const localBlob = await options.getLocalBlob().catch(() => null);
    if (localBlob && localBlob.size > 0) {
      const uploadTarget =
        typeof File !== "undefined" && localBlob instanceof File
          ? localBlob
          : new File([localBlob], options.videoName, {
              type: localBlob.type || "video/mp4",
            });
      const uploadRes = await uploadFn(uploadTarget);
      if (uploadRes.source === "api" && uploadRes.data?.sha256) {
        const syncedHash = uploadRes.data.sha256;
        const syncedUrl = uploadRes.data.cloud_url || serverUrl;
        const retryProgressId = options.createProgressId
          ? options.createProgressId()
          : options.progressId;
        const retryPromise = analyzeFn({
          videoName: options.videoName,
          lesson: options.lesson,
          duration: options.duration,
          hash: syncedHash,
          force: options.force,
          url: syncedUrl,
          progressId: retryProgressId,
        });
        if (retryProgressId) {
          options.onProgressSession?.(retryProgressId);
        }
        const retryRes = await retryPromise;
        return {
          response: retryRes,
          syncedHash,
          syncedUrl,
        };
      }
    }
  }

  return {
    response: firstRes,
    syncedHash: options.hash,
    syncedUrl: options.url,
  };
}

export interface AnalyzeProgressStreamEvent {
  status: string;
  stage: string;
  percent: number;
  stageEnd?: number;
  message?: string;
  updatedAt?: number;
}

export interface AnalyzeProgressStreamHandlers {
  onProgress: (event: AnalyzeProgressStreamEvent) => void;
  onDone?: (event: AnalyzeProgressStreamEvent) => void;
  onError?: (event: AnalyzeProgressStreamEvent) => void;
}

interface EventSourceLike {
  addEventListener(type: string, listener: (ev: { data?: string }) => void): void;
  close(): void;
}

export interface OpenAnalyzeProgressStreamOptions {
  EventSourceCtor?: new (url: string) => EventSourceLike;
  requestTicket?: (purpose: "SSE", resourceId: string) => Promise<string | null>;
  hasAccessToken?: () => boolean;
  initialDelayMs?: number;
  reconnectDelaysMs?: number[];
}

const DEFAULT_SSE_RECONNECT_DELAYS_MS = [250, 750, 1500, 3000, 5000];

/**
 * Mở kênh SSE tới `GET /api/video/analyze-progress/{progressId}/stream` để nhận
 * tiến độ thật mà Python ghi ra tệp mỗi 5 giây và đẩy vào bộ làm mượt 60fps.
 *
 * - Người dùng đã đăng nhập: xin vé ngắn hạn dùng 1 lần (`purpose="SSE"`, AD-4) trước mỗi lần mở.
 * - Khi lỗi mạng/404 sớm/proxy ngắt: đóng ngay `EventSource` cũ (tránh lặp vô hạn vé đã dùng)
 *   và thử nối lại có giới hạn kèm vé mới (F10 FR-7).
 * - Trả về hàm `close()` idempotent dọn sạch cả `EventSource` lẫn timer chờ reconnect.
 */
export function openAnalyzeProgressStream(
  progressId: string,
  handlers: AnalyzeProgressStreamHandlers,
  options?: OpenAnalyzeProgressStreamOptions
): () => void {
  const cleanId = (progressId || "").trim();
  const Ctor =
    options?.EventSourceCtor ??
    (typeof EventSource !== "undefined" ? (EventSource as unknown as new (url: string) => EventSourceLike) : undefined);

  if (!cleanId || !Ctor) {
    return () => {};
  }

  const reconnectDelays = options?.reconnectDelaysMs ?? DEFAULT_SSE_RECONNECT_DELAYS_MS;
  const ticketFn = options?.requestTicket ?? requestAuthTicket;
  const hasAuthFn = options?.hasAccessToken ?? (() => Boolean(getAccessToken()));
  const guestInitialDelayMs = options?.initialDelayMs ?? 80;

  let closed = false;
  let currentEs: EventSourceLike | null = null;
  let retryTimer: ReturnType<typeof setTimeout> | null = null;
  let retryIndex = 0;

  const clearRetryTimer = () => {
    if (retryTimer !== null) {
      clearTimeout(retryTimer);
      retryTimer = null;
    }
  };

  const closeCurrentEs = () => {
    const active = currentEs;
    currentEs = null;
    if (active) {
      try {
        active.close();
      } catch (err) {
        console.debug("Bỏ qua lỗi khi đóng EventSource tiến độ:", err);
      }
    }
  };

  const close = () => {
    if (closed) return;
    closed = true;
    clearRetryTimer();
    closeCurrentEs();
  };

  const parsePayload = (raw?: string): AnalyzeProgressStreamEvent | null => {
    if (!raw) return null;
    try {
      const parsed = JSON.parse(raw) as Partial<AnalyzeProgressStreamEvent>;
      if (!parsed || typeof parsed !== "object") return null;
      return {
        status: typeof parsed.status === "string" ? parsed.status : "running",
        stage: typeof parsed.stage === "string" ? parsed.stage : "whisper",
        percent: typeof parsed.percent === "number" && Number.isFinite(parsed.percent) ? parsed.percent : 0,
        stageEnd:
          typeof parsed.stageEnd === "number" && Number.isFinite(parsed.stageEnd)
            ? parsed.stageEnd
            : undefined,
        message: typeof parsed.message === "string" ? parsed.message : undefined,
        updatedAt: typeof parsed.updatedAt === "number" ? parsed.updatedAt : undefined,
      };
    } catch (err) {
      console.debug("Bỏ qua payload SSE tiến độ không hợp lệ:", err);
      return null;
    }
  };

  const scheduleReconnect = () => {
    if (closed || retryIndex >= reconnectDelays.length) {
      return;
    }
    const delayMs = reconnectDelays[retryIndex++];
    clearRetryTimer();
    retryTimer = setTimeout(() => {
      retryTimer = null;
      void connect(false);
    }, delayMs);
  };

  const connect = async (isFirstAttempt: boolean) => {
    if (closed) return;
    closeCurrentEs();

    const baseUrl = `${API_BASE}/analyze-progress/${encodeURIComponent(cleanId)}/stream`;
    let streamUrl = baseUrl;

    if (hasAuthFn()) {
      let ticket: string | null = null;
      try {
        ticket = await ticketFn("SSE", cleanId);
      } catch (err) {
        console.debug("Không thể xin vé SSE tiến độ:", err);
      }
      if (closed) return;
      if (!ticket) {
        scheduleReconnect();
        return;
      }
      streamUrl = `${baseUrl}?ticket=${encodeURIComponent(ticket)}`;
    } else if (isFirstAttempt && guestInitialDelayMs > 0) {
      clearRetryTimer();
      retryTimer = setTimeout(() => {
        retryTimer = null;
        void connect(false);
      }, guestInitialDelayMs);
      return;
    }

    let es: EventSourceLike;
    try {
      es = new Ctor(streamUrl);
    } catch (err) {
      console.debug("Không thể khởi tạo EventSource tiến độ:", err);
      scheduleReconnect();
      return;
    }
    currentEs = es;

    es.addEventListener("progress", (ev) => {
      if (closed || currentEs !== es) return;
      retryIndex = 0;
      const payload = parsePayload(ev?.data);
      if (payload) {
        handlers.onProgress(payload);
      }
    });

    es.addEventListener("done", (ev) => {
      if (closed || currentEs !== es) return;
      const payload = parsePayload(ev?.data);
      close();
      if (payload) {
        handlers.onDone?.(payload);
      }
    });

    es.addEventListener("error", (ev) => {
      if (closed || currentEs !== es) return;
      const payload = parsePayload(ev?.data);
      if (payload) {
        close();
        handlers.onError?.(payload);
        return;
      }
      // Lỗi mạng / 404 sớm trước khi POST /analyze kịp đăng ký phiên / proxy ngắt:
      // đóng ngay EventSource cũ để trình duyệt KHÔNG tự gọi lại URL chứa vé SSE đã tiêu thụ.
      closeCurrentEs();
      scheduleReconnect();
    });
  };

  void connect(true);
  return close;
}

export interface SaveProjectPayload {
  videoId?: number;
  version?: number;
  user?: string;
  lesson: string;
  video: string;
  videoUrl?: string;
  duration?: number;
  segments: unknown[];
  transcript?: TranscriptData;
  [key: string]: unknown;
}

export interface SaveProjectResponse {
  status: string;
  message: string;
  videoId?: number;
  version?: number;
  user?: string;
  lesson?: string;
  localDirectory?: string;
  cloudUrl?: string;
  r2Url?: string;
  files?: string[];
  savedAt?: number;
  error?: string;
  latestVersion?: number;
  latestSegments?: unknown[];
  latestProject?: Record<string, unknown>;
}

export async function saveProjectToBackend(
  payload: SaveProjectPayload
): Promise<ApiResponse<SaveProjectResponse>> {
  try {
    const res = await apiFetch(`${API_BASE}/save`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });

    if (res.status === 409) {
      const conflictData = (await res.json().catch(() => ({}))) as SaveProjectResponse;
      return {
        data: conflictData,
        error: conflictData.message || "Phiên bản dự án đã cũ, có bản mới hơn trên máy chủ.",
        source: "api",
        status: 409,
      };
    }

    // F02: /save đã chuyển sang bắt buộc đăng nhập. Trả lỗi rõ ràng thay vì
    // để rơi xuống nhánh fallback khiến UI báo "đã lưu cục bộ" (thành công giả).
    if (res.status === 401 || res.status === 403) {
      const body = (await res.json().catch(() => ({}))) as {
        error?: { code?: string; message?: string };
      };
      return {
        error:
          body.error?.message ||
          (res.status === 401
            ? "Cần đăng nhập để lưu dự án."
            : "Bạn không có quyền lưu dự án này."),
        source: "api",
        status: res.status,
      };
    }

    if (!res.ok) {
      throw new Error(`HTTP ${res.status}: ${res.statusText}`);
    }

    const data: SaveProjectResponse = await res.json();
    return { data, source: "api", status: res.status };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể kết nối API lưu dự án",
      source: "fallback",
    };
  }
}

export interface ConcatVideosPayload {
  clips: string[];
  output?: string;
  forceReencode?: boolean;
}

export interface ConcatVideosResponse {
  status: string;
  message: string;
  outputFile?: string;
  outputSizeBytes?: number;
  executionTimeMs?: number;
  totalClips?: number;
}

/**
 * Ghép nối nhiều file clip thành 1 video tổng hợp qua FFmpeg Concat của SV1 (POST /api/video/concat)
 */
export interface MergeSelectedClipsPayload {
  videoName: string;
  videoHash?: string;
  videoUrl?: string;
  lesson: string;
  user?: string;
  segments: Array<{
    start: number;
    end: number;
    topic?: string;
    videoName?: string;
    videoUrl?: string;
    videoHash?: string;
  }>;
}

export interface MergeSelectedClipsResponse {
  status: string;
  message: string;
  file: string;
  outputFile: string;
  downloadUrl: string;
  protectedDownloadUrl?: string;
  protectedPreviewUrl?: string;
  outputSizeBytes?: number;
  executionTimeMs?: number;
  mergedCount: number;
}

/**
 * Cắt và ghép các phân đoạn được tích chọn trên Timeline (kể cả cách quãng) thành 1 file MP4 (POST /api/video/merge-clips).
 */
export async function mergeSelectedClipsBackend(
  payload: MergeSelectedClipsPayload
): Promise<ApiResponse<MergeSelectedClipsResponse>> {
  const validSegments = (payload.segments || []).filter(
    (s) => Number.isFinite(s.start) && Number.isFinite(s.end) && s.start >= 0 && s.end > s.start
  );
  if (validSegments.length < 2) {
    return {
      error: "Cần tích chọn ít nhất 2 phân đoạn hợp lệ để gộp thành 1 video.",
      source: "fallback",
    };
  }

  try {
    const res = await apiFetch(`${API_BASE}/merge-clips`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        videoName: payload.videoName,
        videoHash: payload.videoHash,
        videoUrl: payload.videoUrl,
        lesson: payload.lesson || "clips",
        user: payload.user || "admin",
        segments: validSegments,
        async: true,
      }),
    });

    if (!res.ok) {
      let errorMsg = `HTTP ${res.status}: ${res.statusText}`;
      try {
        const errJson = (await res.json()) as { error?: string | { message?: string } };
        if (typeof errJson.error === "string") {
          errorMsg = errJson.error;
        } else if (errJson.error && typeof errJson.error.message === "string") {
          errorMsg = errJson.error.message;
        }
      } catch {
        // Bỏ qua nếu body không phải JSON
      }
      throw new Error(errorMsg);
    }

    const rawData = await res.json();
    const data = await resolveAsyncExportResult<MergeSelectedClipsResponse>(rawData);
    if (data.outputFile) {
      data.protectedDownloadUrl = await resolveProtectedDownloadClipUrl(data.outputFile);
      data.protectedPreviewUrl = await resolveProtectedPreviewClipUrl(data.outputFile);
    }
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể gộp các phân đoạn đã chọn",
      source: "fallback",
    };
  }
}

export async function submitConcatVideos(
  payload: ConcatVideosPayload
): Promise<ApiResponse<ConcatVideosResponse>> {
  try {
    const res = await apiFetch(`${API_BASE}/concat`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });

    if (!res.ok) {
      let errorMsg = `HTTP ${res.status}: ${res.statusText}`;
      try {
        const errJson = await res.json();
        if (errJson && errJson.error) {
          errorMsg = errJson.error;
        }
      } catch {}
      throw new Error(errorMsg);
    }

    const data: ConcatVideosResponse = await res.json();
    return { data, source: "api" };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : "Không thể kết nối API ghép nối video (Video Concat)",
      source: "fallback",
    };
  }
}

/**
 * Gửi yêu cầu xóa một phân đoạn (segment) tới Backend API.
 */
export async function deleteSegmentBackend(
  videoId: string | number,
  segmentId: string
): Promise<ApiResponse<{ deleted: boolean; message: string; segments?: Segment[] }>> {
  try {
    const res = await apiFetch(`${API_BASE}/${videoId}/segments/${encodeURIComponent(segmentId)}`, {
      method: "DELETE",
    });
    if (res.ok) {
      const data = await res.json();
      return { data, source: "api" };
    }
    return { error: `HTTP ${res.status}`, source: "fallback" };
  } catch (err) {
    return { error: String(err), source: "fallback" };
  }
}

export interface SaveSegmentsResponse {
  status: string;
  videoId: number;
  totalTopics: number;
  message: string;
}

/**
 * Lấy cấu trúc phân đoạn từ Database theo Video ID (GET /api/video/{id}/segments)
 */
export async function getSegments(
  videoId: number
): Promise<ApiResponse<SegmentsData>> {
  try {
    const res = await apiFetch(buildVideoSegmentsUrl(videoId), {
      method: "GET",
      headers: { "Content-Type": "application/json" },
      cache: "no-store",
    });

    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }

    const data: SegmentsData = await res.json();
    return { data, source: "api" };
  } catch (err) {
    const message = err instanceof Error ? err.message : "Không thể lấy danh sách phân đoạn từ Database";
    return {
      error: message,
      source: "fallback",
    };
  }
}

/**
 * Lưu trực tiếp cấu trúc phân đoạn vào Database theo Video ID (POST /api/video/{id}/segments)
 */
export async function saveSegments(
  videoId: number,
  segs: Segment[]
): Promise<ApiResponse<SaveSegmentsResponse>> {
  try {
    const res = await apiFetch(buildVideoSegmentsUrl(videoId), {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(segs),
    });

    if (!res.ok) {
      throw new Error(`HTTP error ${res.status}: ${res.statusText}`);
    }

    const data: SaveSegmentsResponse = await res.json();
    return { data, source: "api" };
  } catch (err) {
    const message = err instanceof Error ? err.message : "Không thể lưu phân đoạn vào Database";
    return {
      error: message,
      source: "fallback",
    };
  }
}

export interface HighlightsResponse {
  videoId: number;
  highlights: VideoHighlight[];
}

export interface ExportHighlightReelResponse {
  status: string;
  videoId: number;
  clipCount: number;
  totalDurationSec: number;
  fileName: string;
  /** Đường dẫn tải về do backend trả (đã có sẵn các tham số). */
  downloadUrl?: string;
  fileSizeBytes?: number;
}

export function buildVideoHighlightsUrl(videoId: number | string): string {
  return `${BACKEND_ORIGIN}/api/v1/videos/${videoId}/highlights`;
}

async function requestHighlightJson<T>(
  url: string,
  init: RequestInit,
  fallbackError: string
): Promise<ApiResponse<T>> {
  try {
    const res = await apiFetch(url, {
      ...init,
      headers: {
        "Content-Type": "application/json",
        ...(init.headers || {}),
      },
    });
    if (!res.ok) {
      const errBody = (await res.json().catch(() => ({}))) as { message?: string; error?: string };
      return {
        error: errBody.message || errBody.error || `HTTP ${res.status}: ${res.statusText}`,
        source: "fallback",
        status: res.status,
      };
    }
    const data = (await res.json()) as T;
    return { data, source: "api", status: res.status };
  } catch (err) {
    return {
      error: err instanceof Error ? err.message : fallbackError,
      source: "fallback",
    };
  }
}

export function fetchHighlights(videoId: number): Promise<ApiResponse<HighlightsResponse>> {
  return requestHighlightJson<HighlightsResponse>(
    buildVideoHighlightsUrl(videoId),
    { method: "GET", cache: "no-store" },
    "Không thể tải danh sách Highlight"
  );
}

export function generateHighlights(
  videoId: number,
  options?: { maxClips?: number; targetDurationSec?: number }
): Promise<ApiResponse<HighlightsResponse>> {
  return requestHighlightJson<HighlightsResponse>(
    `${buildVideoHighlightsUrl(videoId)}/generate`,
    {
      method: "POST",
      body: JSON.stringify({
        maxClips: options?.maxClips ?? 5,
        targetDurationSec: options?.targetDurationSec ?? 90,
      }),
    },
    "Không thể tạo AI Highlight"
  );
}

export function createHighlight(
  videoId: number,
  payload: {
    title: string;
    reason?: string;
    startSec: number;
    endSec: number;
    startId?: string;
    endId?: string;
  }
): Promise<ApiResponse<VideoHighlight>> {
  return requestHighlightJson<VideoHighlight>(
    buildVideoHighlightsUrl(videoId),
    { method: "POST", body: JSON.stringify(payload) },
    "Không thể thêm Highlight"
  );
}

export function updateHighlight(
  videoId: number,
  highlightId: number,
  patch: { selected?: boolean; title?: string; startSec?: number; endSec?: number }
): Promise<ApiResponse<VideoHighlight>> {
  return requestHighlightJson<VideoHighlight>(
    `${buildVideoHighlightsUrl(videoId)}/${highlightId}`,
    { method: "PATCH", body: JSON.stringify(patch) },
    "Không thể cập nhật Highlight"
  );
}

export function deleteHighlight(
  videoId: number,
  highlightId: number
): Promise<ApiResponse<{ status: string; id: number }>> {
  return requestHighlightJson<{ status: string; id: number }>(
    `${buildVideoHighlightsUrl(videoId)}/${highlightId}`,
    { method: "DELETE" },
    "Không thể xóa Highlight"
  );
}

export function exportHighlightReel(
  videoId: number,
  outputName?: string
): Promise<ApiResponse<ExportHighlightReelResponse>> {
  return requestHighlightJson<ExportHighlightReelResponse>(
    `${buildVideoHighlightsUrl(videoId)}/export`,
    {
      method: "POST",
      body: JSON.stringify({ outputName: outputName || "highlight_reel.mp4" }),
    },
    "Không thể xuất video Highlight Reel"
  );
}

/**
 * Tải tệp Highlight Reel vừa xuất về máy người dùng.
 *
 * <p>Backend cần header Authorization nên không thể dùng thẻ <a href> trần —
 * tải bằng fetch rồi tạo blob URL.
 */
export async function downloadHighlightReel(
  videoId: number,
  fileName?: string
): Promise<boolean> {
  const token = getAccessToken();
  const params = new URLSearchParams();
  if (fileName) params.set("fileName", fileName);
  const query = params.toString();
  const url = `${buildVideoHighlightsUrl(videoId)}/export/download${query ? `?${query}` : ""}`;

  try {
    const res = await fetch(url, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    });
    if (!res.ok) return false;
    const blob = await res.blob();
    const objectUrl = URL.createObjectURL(blob);
    try {
      triggerBrowserDownload(objectUrl, fileName || "highlight_reel.mp4");
    } finally {
      // Thu hồi sau khi trình duyệt kịp bắt đầu tải.
      setTimeout(() => URL.revokeObjectURL(objectUrl), 10_000);
    }
    return true;
  } catch {
    return false;
  }
}
