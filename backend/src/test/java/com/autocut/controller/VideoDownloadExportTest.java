package com.autocut.controller;

import com.autocut.auth.AccessService;
import com.autocut.auth.AuthPrincipal;
import com.autocut.repository.VideoRepository;
import com.autocut.service.CacheService;
import com.autocut.service.CloudflareR2Service;
import com.autocut.service.ConfigService;
import com.autocut.video.VideoConcat;
import com.autocut.video.VideoCutter;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression TDD tests for real export download bugs:
 * 1) download-clip doubling users/<ownerKey>/ prefix sent by frontend normalizeClipPath
 * 2) download-clip and export-dir failing on combined/merged_*.mp4 files
 * 3) UTF-8 Vietnamese filename encoding in Content-Disposition
 * 4) download-zip enforcing owner scope on selected paths and accepting relative user paths
 */
class VideoDownloadExportTest {

    private static final long OWNER_ID = 9501L;

    @TempDir
    Path tempDir;

    private Path outputRoot;
    private MockMvc mvc;

    @BeforeEach
    void setUp() throws Exception {
        outputRoot = Files.createDirectories(tempDir.resolve("output"));
        Path uploadsRoot = Files.createDirectories(tempDir.resolve("uploads"));

        ConfigService config = Mockito.mock(ConfigService.class);
        Mockito.when(config.getEnv(Mockito.anyString(), Mockito.any())).thenReturn(null);
        Mockito.when(config.getEnv(Mockito.eq("STORAGE_OUTPUT_DIR"), Mockito.any()))
                .thenReturn(outputRoot.toString());
        Mockito.when(config.getEnv(Mockito.eq("STORAGE_UPLOADS_DIR"), Mockito.any()))
                .thenReturn(uploadsRoot.toString());

        VideoController controller = new VideoController(
                Mockito.mock(CacheService.class),
                config,
                Mockito.mock(CloudflareR2Service.class),
                Mockito.mock(VideoRepository.class),
                Mockito.mock(VideoCutter.class),
                Mockito.mock(VideoConcat.class)
        );
        controller.setAccessService(Mockito.mock(AccessService.class));

        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return AuthPrincipal.class.equals(parameter.getParameterType());
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter,
                                                  ModelAndViewContainer mav,
                                                  NativeWebRequest request,
                                                  WebDataBinderFactory binderFactory) {
                        return new AuthPrincipal(
                                OWNER_ID, "owner@test.local", "INSTRUCTOR", false, "jti-owner");
                    }
                })
                .build();
    }

    @Test
    @DisplayName("download-clip serves frontend users/<id>/... relative path and encodes UTF-8 filename")
    void downloadClip_acceptsUsersPrefixedPathAndUtf8Filename() throws Exception {
        Path lessonDir = Files.createDirectories(
                outputRoot.resolve("users").resolve(String.valueOf(OWNER_ID)).resolve("Bài_08"));
        byte[] expectedBytes = new byte[]{0, 1, 2, 3, 4, 5};
        Files.write(lessonDir.resolve("01_Vòng_lặp.mp4"), expectedBytes);

        MvcResult result = mvc.perform(get("/api/video/download-clip")
                        .param("path", "users/" + OWNER_ID + "/Bài_08/01_Vòng_lặp.mp4"))
                .andExpect(status().isOk())
                .andReturn();

        Assertions.assertArrayEquals(expectedBytes, result.getResponse().getContentAsByteArray());
        String disposition = result.getResponse().getHeader(HttpHeaders.CONTENT_DISPOSITION);
        Assertions.assertNotNull(disposition);
        Assertions.assertTrue(disposition.contains("filename*=UTF-8''"),
                "Content-Disposition must use RFC 5987 UTF-8 encoding for Vietnamese filenames, got: " + disposition);
    }

    @Test
    @DisplayName("download-clip serves merged MP4 from output/combined/ and blocks traversal or foreign users")
    void downloadClip_servesCombinedMergedFileAndPreservesOwnerIsolation() throws Exception {
        Path combinedDir = Files.createDirectories(outputRoot.resolve("combined"));
        byte[] mergedBytes = new byte[]{9, 8, 7, 6};
        Files.write(combinedDir.resolve("merged_12345.mp4"), mergedBytes);

        Path foreignDir = Files.createDirectories(outputRoot.resolve("users").resolve("9999"));
        Files.write(foreignDir.resolve("secret.mp4"), new byte[]{1, 1, 1});

        MvcResult mergedResult = mvc.perform(get("/api/video/download-clip")
                        .param("path", "combined/merged_12345.mp4"))
                .andExpect(status().isOk())
                .andReturn();
        Assertions.assertArrayEquals(mergedBytes, mergedResult.getResponse().getContentAsByteArray());

        mvc.perform(get("/api/video/download-clip")
                        .param("path", "combined/../users/9999/secret.mp4"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/video/download-clip")
                        .param("path", "users/9999/secret.mp4"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("download-zip selected paths resolves owner-relative/combined paths and excludes foreign users")
    void downloadZip_filtersForeignPathsAndSupportsRelativeAndCombined() throws Exception {
        Path ownerLesson = Files.createDirectories(
                outputRoot.resolve("users").resolve(String.valueOf(OWNER_ID)).resolve("Bai08"));
        Files.write(ownerLesson.resolve("clip_01.mp4"), new byte[]{1, 2, 3});
        Path combinedDir = Files.createDirectories(outputRoot.resolve("combined"));
        Files.write(combinedDir.resolve("merged_1.mp4"), new byte[]{4, 5, 6});

        Path foreignDir = Files.createDirectories(outputRoot.resolve("users").resolve("9999").resolve("Bai08"));
        Files.write(foreignDir.resolve("secret.mp4"), new byte[]{7, 8, 9});

        byte[] zipBytes = mvc.perform(get("/api/video/download-zip")
                        .param("lesson", "Bai08")
                        .param("paths", "Bai08/clip_01.mp4")
                        .param("paths", "combined/merged_1.mp4")
                        .param("paths", "users/9999/Bai08/secret.mp4"))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();

        List<String> entryNames = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entryNames.add(entry.getName());
            }
        }
        Assertions.assertEquals(List.of("clip_01.mp4", "merged_1.mp4"), entryNames);

        mvc.perform(get("/api/video/download-zip")
                        .param("lesson", "Bai08")
                        .param("paths", "users/9999/Bai08/secret.mp4"))
                .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("deleteExportDirectory removes merged combined file and users/<id>/<lesson> while protecting combined folder")
    void deleteExportDirectory_handlesCombinedFileAndUserPrefixedDir() throws Exception {
        Path combinedDir = Files.createDirectories(outputRoot.resolve("combined"));
        Path mergedFile = Files.write(combinedDir.resolve("merged_999.mp4"), new byte[]{1, 2});

        Path userLesson = Files.createDirectories(
                outputRoot.resolve("users").resolve(String.valueOf(OWNER_ID)).resolve("Bai08"));
        Files.write(userLesson.resolve("c1.mp4"), new byte[]{3, 4});

        mvc.perform(delete("/api/video/export-dir").param("path", "combined/merged_999.mp4"))
                .andExpect(status().isOk());
        Assertions.assertFalse(Files.exists(mergedFile));

        mvc.perform(delete("/api/video/export-dir").param("path", "combined"))
                .andExpect(status().isBadRequest());
        Assertions.assertTrue(Files.isDirectory(combinedDir));

        mvc.perform(delete("/api/video/export-dir").param("path", "users/" + OWNER_ID + "/Bai08"))
                .andExpect(status().isOk());
        Assertions.assertFalse(Files.exists(userLesson));
    }
}
