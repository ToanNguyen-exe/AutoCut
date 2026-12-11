package com.autocut.service;

import com.autocut.auth.AccessService;
import com.autocut.auth.AuthException;
import com.autocut.auth.AuthPrincipal;
import com.autocut.auth.Permission;
import com.autocut.dto.Models.Sentence;
import com.autocut.dto.Models.TranscriptDTO;
import com.autocut.entity.TopicEntity;
import com.autocut.entity.VideoEntity;
import com.autocut.entity.VideoPartEntity;
import com.autocut.repository.TopicRepository;
import com.autocut.repository.VideoPartRepository;
import com.autocut.repository.VideoRepository;
import com.autocut.subtitle.CueBuildResult;
import com.autocut.subtitle.CueBuilder;
import com.autocut.subtitle.SubtitleCue;
import com.autocut.subtitle.SubtitleException;
import com.autocut.video.PathOutsideRootException;
import com.autocut.video.PathSlugifier;
import com.autocut.video.SafePaths;
import com.autocut.video.VideoProps;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Locale;

/**
 * Nghiệp vụ sinh phụ đề SRT/VTT từ transcript đã chỉnh sửa (F23 §6.2 & §6.3).
 */
@Service
public class SubtitleService {

    private static final Logger log = LoggerFactory.getLogger(SubtitleService.class);

    public static final String CONTENT_TYPE_SRT = "application/x-subrip; charset=UTF-8";
    public static final String CONTENT_TYPE_VTT = "text/vtt; charset=UTF-8";

    public record SubtitleFile(
            String fileName,
            String contentType,
            String content,
            boolean approximate,
            int fastCueCount
    ) {}

    public record ClipSubtitleResult(
            String srtContent,
            List<SubtitleCue> cues,
            boolean approximate,
            int fastCueCount
    ) {}

    private final AccessService accessService;
    private final SegmentPersistenceService segmentPersistenceService;
    private final VideoRepository videoRepository;
    private final TopicRepository topicRepository;
    private final VideoPartRepository videoPartRepository;
    private final VideoProps videoProps;
    private final ObjectMapper objectMapper;
    private ConfigService configService;

    @Autowired
    public SubtitleService(
            AccessService accessService,
            SegmentPersistenceService segmentPersistenceService,
            VideoRepository videoRepository,
            TopicRepository topicRepository,
            VideoPartRepository videoPartRepository,
            VideoProps videoProps
    ) {
        this(accessService, segmentPersistenceService, videoRepository, topicRepository,
                videoPartRepository, videoProps, new ObjectMapper());
    }

    public SubtitleService(
            AccessService accessService,
            SegmentPersistenceService segmentPersistenceService,
            VideoRepository videoRepository,
            TopicRepository topicRepository,
            VideoPartRepository videoPartRepository,
            VideoProps videoProps,
            ObjectMapper objectMapper
    ) {
        this.accessService = accessService;
        this.segmentPersistenceService = segmentPersistenceService;
        this.videoRepository = videoRepository;
        this.topicRepository = topicRepository;
        this.videoPartRepository = videoPartRepository;
        this.videoProps = videoProps;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
    }

    /** Nạp ConfigService tùy chọn để đồng bộ padding_start/padding_end từ config.yaml với VideoCutter. */
    @Autowired(required = false)
    public void setConfigService(ConfigService configService) {
        this.configService = configService;
    }

    /**
     * Sinh phụ đề toàn bộ video gốc từ transcript trong DB (ưu tiên bản đã chỉnh sửa F32).
     */
    @Transactional(readOnly = true)
    public SubtitleFile generateVideoSubtitles(AuthPrincipal principal, Long videoId, String format) {
        accessService.require(principal, videoId, Permission.VIEW);
        String ext = normalizeFormat(format);

        VideoEntity video = videoRepository.findById(videoId)
                .orElseThrow(() -> new AuthException(HttpStatus.NOT_FOUND, "VIDEO_NOT_FOUND", "Không tìm thấy video."));
        TranscriptDTO transcript = loadTranscriptForVideo(video);
        if (transcript == null || transcript.sentences() == null || transcript.sentences().isEmpty()) {
            throw new SubtitleException(HttpStatus.NOT_FOUND, "TRANSCRIPT_NOT_FOUND",
                    "Video chưa có transcript để tạo phụ đề.");
        }

        CueBuildResult result = CueBuilder.build(transcript.sentences());
        String body = formatCues(result.cues(), ext);
        String baseName = stripExtension(video.getFileName(), "video_" + videoId);
        return new SubtitleFile(
                baseName + "." + ext,
                contentTypeFor(ext),
                body,
                result.approximate(),
                result.fastCueCount()
        );
    }

    /**
     * Sinh phụ đề riêng cho một clip (topic + part), đã dịch mốc theo padding và intro offset (F23 FR-4, FR-4b).
     */
    @Transactional(readOnly = true)
    public SubtitleFile generateTopicSubtitles(AuthPrincipal principal, Long topicId, int partNo, String format) {
        // AD-2: luôn kiểm tồn tại + quyền xem TRƯỚC khi kiểm định dạng, và trả cùng 1 mã lỗi 404 TOPIC_NOT_FOUND
        // cho cả hai trường hợp (topic không tồn tại hoặc thuộc người khác) để chống dò ID.
        TopicEntity topic = topicRepository.findById(topicId)
                .orElseThrow(SubtitleService::topicNotFound);

        VideoEntity video = topic.getSection() != null ? topic.getSection().getVideo() : null;
        if (video == null) {
            throw topicNotFound();
        }
        try {
            accessService.require(principal, video, Permission.VIEW);
        } catch (AuthException ex) {
            if (ex.getStatus() == HttpStatus.NOT_FOUND) {
                throw topicNotFound();
            }
            throw ex;
        }

        String ext = normalizeFormat(format);

        double rangeStart;
        double rangeEnd;
        double introOffsetSec = 0.0;
        List<VideoPartEntity> parts = videoPartRepository.findByTopicIdOrderByPartNoAsc(topicId);
        if (!parts.isEmpty()) {
            VideoPartEntity matched = parts.stream()
                    .filter(p -> p.getPartNo() != null && p.getPartNo() == partNo)
                    .findFirst()
                    .orElseThrow(() -> new SubtitleException(HttpStatus.NOT_FOUND, "VIDEO_PART_NOT_FOUND",
                            "Không tìm thấy phần " + partNo + " của phân đoạn."));
            rangeStart = matched.getStartTime() != null ? matched.getStartTime() : topic.getStartTime();
            rangeEnd = matched.getEndTime() != null ? matched.getEndTime() : topic.getEndTime();
        } else {
            if (partNo != 1) {
                throw new SubtitleException(HttpStatus.NOT_FOUND, "VIDEO_PART_NOT_FOUND",
                        "Không tìm thấy phần " + partNo + " của phân đoạn.");
            }
            rangeStart = topic.getStartTime() != null ? topic.getStartTime() : 0.0;
            rangeEnd = topic.getEndTime() != null ? topic.getEndTime() : 0.0;
        }

        TranscriptDTO transcript = loadTranscriptForVideo(video);
        if (transcript == null || transcript.sentences() == null || transcript.sentences().isEmpty()) {
            throw new SubtitleException(HttpStatus.NOT_FOUND, "TRANSCRIPT_NOT_FOUND",
                    "Video chưa có transcript để tạo phụ đề.");
        }

        double padStart = configService != null
                ? configService.getPaddingStart()
                : (videoProps != null ? videoProps.getPaddingStart() : 0.3);
        double padEnd = configService != null
                ? configService.getPaddingEnd()
                : (videoProps != null ? videoProps.getPaddingEnd() : 0.5);
        double totalDuration = video.getDuration() != null && video.getDuration() > 0
                ? video.getDuration()
                : transcript.duration();
        double paddedStart = Math.max(0.0, rangeStart - padStart);
        double paddedEnd = totalDuration > 0 ? Math.min(totalDuration, rangeEnd + padEnd) : (rangeEnd + padEnd);

        ClipSubtitleResult clipResult = buildClipSubtitles(transcript.sentences(), paddedStart, paddedEnd, introOffsetSec);
        String body = formatCues(clipResult.cues(), ext);
        String slug = (topic.getSlug() != null && !topic.getSlug().isBlank())
                ? topic.getSlug()
                : "topic_" + topicId;
        String suffix = parts.size() > 1 ? "_Phan" + partNo : "";
        return new SubtitleFile(
                slug + suffix + "." + ext,
                contentTypeFor(ext),
                body,
                clipResult.approximate(),
                clipResult.fastCueCount()
        );
    }

    /**
     * Xây dựng danh sách cue cho toàn bộ video MỘT LẦN duy nhất để tái sử dụng cho nhiều clip (tránh lặp CPU).
     */
    public CueBuildResult buildVideoCues(List<Sentence> sentences) {
        if (sentences == null || sentences.isEmpty()) {
            return new CueBuildResult(List.of(), false, 0);
        }
        return CueBuilder.build(sentences);
    }

    /**
     * Cắt & dịch mốc từ danh sách cue toàn video đã build sẵn theo khoảng `[paddedStart, paddedEnd]` + `introOffsetSec`.
     */
    public ClipSubtitleResult clipVideoCues(
            CueBuildResult fullVideoCues,
            double paddedStart,
            double paddedEnd,
            double introOffsetSec
    ) {
        if (fullVideoCues == null || fullVideoCues.cues().isEmpty()) {
            return new ClipSubtitleResult("", List.of(), false, 0);
        }
        List<SubtitleCue> clipped = CueBuilder.clipCues(fullVideoCues.cues(), paddedStart, paddedEnd, introOffsetSec);
        int fastCount = (int) clipped.stream().filter(SubtitleCue::fast).count();
        return new ClipSubtitleResult(CueBuilder.toSrt(clipped), clipped, fullVideoCues.approximate(), fastCount);
    }

    /**
     * Hàm tiện ích tái sử dụng khi cắt 1 clip đơn lẻ: build cue và cắt theo `[paddedStart, paddedEnd]`.
     */
    public ClipSubtitleResult buildClipSubtitles(
            List<Sentence> sentences,
            double paddedStart,
            double paddedEnd,
            double introOffsetSec
    ) {
        return clipVideoCues(buildVideoCues(sentences), paddedStart, paddedEnd, introOffsetSec);
    }

    /**
     * Đổi phần mở rộng tên tệp sang `.srt`; nếu tên tệp không có đuôi thì nối `.srt` để không ghi đè tệp video gốc.
     */
    public static String replaceExtensionWithSrt(String fileName) {
        if (fileName == null || fileName.isBlank()) {
            return "subtitle.srt";
        }
        int lastSlash = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > lastSlash + 1) {
            return fileName.substring(0, lastDot) + ".srt";
        }
        return fileName + ".srt";
    }

    /**
     * Nạp transcript đã lưu trong DB theo videoId, fallback sang cache/transcripts trên đĩa nếu DB chưa có.
     */
    @Transactional(readOnly = true)
    public TranscriptDTO loadTranscriptForVideoId(Long videoId) {
        if (videoId == null || videoRepository == null) {
            return null;
        }
        return videoRepository.findById(videoId).map(this::loadTranscriptForVideo).orElse(null);
    }

    /**
     * Nạp transcript từ cache/transcripts trên đĩa theo mã băm hoặc tên tệp video (hỗ trợ flow cắt Studio chưa gắn videoId).
     * Dùng tách tên thuần chuỗi + SafePaths để không lỗi InvalidPathException với URL trên Windows và tuân thủ F04.
     */
    public TranscriptDTO loadTranscriptFromDisk(String sha256Hash, String videoFileName) {
        if (objectMapper == null) {
            return null;
        }
        if (sha256Hash != null && sha256Hash.matches("^[0-9a-fA-F]{64}$")) {
            String cacheFileName = sha256Hash + "_transcript.json";
            TranscriptDTO fromCache = readSafeTranscriptCandidate(Paths.get("cache"), cacheFileName);
            if (fromCache == null) {
                fromCache = readSafeTranscriptCandidate(Paths.get("..", "cache"), cacheFileName);
            }
            if (fromCache != null) {
                return fromCache;
            }
        }
        if (videoFileName != null && !videoFileName.isBlank()) {
            String cleanName = extractBaseFileName(videoFileName)
                    .replaceFirst("^[0-9a-fA-F]{64}_", "");
            String stem = PathSlugifier.slugify(stripExtension(cleanName, "video"));
            String dedicatedName = stem + "_transcript.json";
            TranscriptDTO dedicated = readSafeTranscriptCandidate(Paths.get("transcripts"), dedicatedName);
            if (dedicated == null) {
                dedicated = readSafeTranscriptCandidate(Paths.get("..", "transcripts"), dedicatedName);
            }
            if (dedicated != null) {
                return dedicated;
            }
        }
        return null;
    }

    private TranscriptDTO readSafeTranscriptCandidate(Path baseDir, String fileName) {
        try {
            Path safePath = SafePaths.resolveWithin(baseDir, fileName);
            return readTranscriptCandidate(safePath);
        } catch (PathOutsideRootException ex) {
            log.warn("Chặn đường dẫn transcript không hợp lệ: {}", ex.getMessage());
            return null;
        }
    }

    private TranscriptDTO loadTranscriptForVideo(VideoEntity video) {
        if (video == null) {
            return null;
        }
        if (segmentPersistenceService != null && video.getId() != null) {
            TranscriptDTO dbTranscript = segmentPersistenceService.getTranscriptFromDatabase(video.getId());
            if (dbTranscript != null && dbTranscript.sentences() != null && !dbTranscript.sentences().isEmpty()) {
                return dbTranscript;
            }
        }
        return loadTranscriptFromDisk(video.getSha256Hash(), video.getFileName());
    }

    private TranscriptDTO readTranscriptCandidate(Path candidate) {
        if (candidate == null || !Files.isRegularFile(candidate)) {
            return null;
        }
        try {
            TranscriptDTO dto = objectMapper.readValue(candidate.toFile(), TranscriptDTO.class);
            if (dto != null && dto.sentences() != null && !dto.sentences().isEmpty()) {
                return dto;
            }
        } catch (Exception ex) {
            log.warn("Không thể đọc tệp transcript {}: {}", candidate.getFileName(), ex.getMessage());
        }
        return null;
    }

    private static String normalizeFormat(String format) {
        if (format == null || format.isBlank()) {
            return "srt";
        }
        String norm = format.trim().toLowerCase(Locale.ROOT);
        if ("srt".equals(norm) || "vtt".equals(norm)) {
            return norm;
        }
        throw new SubtitleException(HttpStatus.BAD_REQUEST, "INVALID_SUBTITLE_FORMAT",
                "Định dạng phụ đề không hợp lệ. Chỉ hỗ trợ 'srt' hoặc 'vtt'.");
    }

    private static String formatCues(List<SubtitleCue> cues, String ext) {
        return "vtt".equals(ext) ? CueBuilder.toVtt(cues) : CueBuilder.toSrt(cues);
    }

    private static String contentTypeFor(String ext) {
        return "vtt".equals(ext) ? CONTENT_TYPE_VTT : CONTENT_TYPE_SRT;
    }

    private static AuthException topicNotFound() {
        return new AuthException(HttpStatus.NOT_FOUND, "TOPIC_NOT_FOUND", "Không tìm thấy phân đoạn yêu cầu.");
    }

    /** Trích tên tệp cuối cùng bằng chuỗi thuần (an toàn với URL https://..., query ?sig=..., và dấu ':' trên Windows). */
    private static String extractBaseFileName(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String trimmed = raw.trim();
        int qIdx = trimmed.indexOf('?');
        if (qIdx >= 0) {
            trimmed = trimmed.substring(0, qIdx);
        }
        int hashIdx = trimmed.indexOf('#');
        if (hashIdx >= 0) {
            trimmed = trimmed.substring(0, hashIdx);
        }
        int slashIdx = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        return slashIdx >= 0 ? trimmed.substring(slashIdx + 1) : trimmed;
    }

    private static String stripExtension(String fileName, String fallback) {
        if (fileName == null || fileName.isBlank()) {
            return fallback;
        }
        String base = extractBaseFileName(fileName);
        int dot = base.lastIndexOf('.');
        String stem = dot > 0 ? base.substring(0, dot) : base;
        String safe = stem.replaceAll("[^a-zA-Z0-9._-]", "_");
        return safe.isBlank() ? fallback : safe;
    }
}
