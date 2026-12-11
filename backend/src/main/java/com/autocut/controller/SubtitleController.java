package com.autocut.controller;

import com.autocut.auth.AuthPrincipal;
import com.autocut.service.SubtitleService;
import com.autocut.service.SubtitleService.SubtitleFile;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;

/**
 * API xuất phụ đề SRT/VTT cho video gốc và từng phân đoạn clip (F23 §6.2, AD-2, AD-5).
 */
@RestController
@RequestMapping("/api/v1")
public class SubtitleController {

    private final SubtitleService subtitleService;

    public SubtitleController(SubtitleService subtitleService) {
        this.subtitleService = subtitleService;
    }

    @GetMapping("/videos/{videoId}/subtitles")
    public ResponseEntity<String> getVideoSubtitles(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("videoId") Long videoId,
            @RequestParam(value = "format", defaultValue = "srt") String format
    ) {
        SubtitleFile file = subtitleService.generateVideoSubtitles(principal, videoId, format);
        return buildSubtitleResponse(file);
    }

    @GetMapping("/topics/{topicId}/subtitles")
    public ResponseEntity<String> getTopicSubtitles(
            @AuthenticationPrincipal AuthPrincipal principal,
            @PathVariable("topicId") Long topicId,
            @RequestParam(value = "format", defaultValue = "srt") String format,
            @RequestParam(value = "part", defaultValue = "1") int part
    ) {
        SubtitleFile file = subtitleService.generateTopicSubtitles(principal, topicId, part, format);
        return buildSubtitleResponse(file);
    }

    private static ResponseEntity<String> buildSubtitleResponse(SubtitleFile file) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(file.contentType()));
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Subtitle-Approximate", String.valueOf(file.approximate()));
        headers.set("X-Subtitle-Fast-Cues", String.valueOf(file.fastCueCount()));
        return ResponseEntity.ok().headers(headers).body(file.content());
    }
}
