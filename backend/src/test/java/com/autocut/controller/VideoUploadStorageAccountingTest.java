package com.autocut.controller;

import com.autocut.entity.UserEntity;
import com.autocut.entity.VideoEntity;
import com.autocut.repository.UserRepository;
import com.autocut.repository.VideoRepository;
import com.autocut.service.CacheService;
import com.autocut.service.CloudflareR2Service;
import com.autocut.service.ConfigService;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockMultipartFile;

import java.util.Map;
import java.util.Optional;

class VideoUploadStorageAccountingTest {

    private VideoRepository videoRepository;
    private UserRepository userRepository;
    private CloudflareR2Service r2Service;
    private VideoController controller;

    @BeforeEach
    void setUp() {
        videoRepository = Mockito.mock(VideoRepository.class);
        userRepository = Mockito.mock(UserRepository.class);
        r2Service = Mockito.mock(CloudflareR2Service.class);
        controller = new VideoController(new CacheService(), new ConfigService(), r2Service, videoRepository);
        controller.setUserRepository(userRepository);
    }

    @Test
    void uploadCapNhatDungLuongVaDuaKhoaR2VaoThuMucNguoiDung() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "bai-giang.mp4", "video/mp4", new byte[]{1, 2, 3, 4});

        Mockito.when(videoRepository.findBySha256Hash(Mockito.anyString())).thenReturn(Optional.empty());
        Mockito.when(videoRepository.save(Mockito.any(VideoEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        Mockito.when(videoRepository.sumFileSizeByOwner(10L)).thenReturn(4096L);

        UserEntity owner = new UserEntity("u@x.vn", "h", "U", "INSTRUCTOR");
        owner.setId(10L);
        Mockito.when(userRepository.findById(10L)).thenReturn(Optional.of(owner));

        com.autocut.auth.AuthPrincipal principal = new com.autocut.auth.AuthPrincipal(
                10L, "u@x.vn", "INSTRUCTOR", false, "jti");

        ResponseEntity<Map<String, Object>> res = controller.uploadSampleVideo(principal, file);

        Assertions.assertEquals(200, res.getStatusCode().value());
        Assertions.assertEquals(4096L, owner.getStorageUsedBytes(), "users.storage_used_bytes phải được cập nhật sau upload");
        Mockito.verify(userRepository).save(owner);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        Mockito.verify(r2Service).uploadFile(Mockito.any(), keyCaptor.capture());
        String key = keyCaptor.getValue();
        Assertions.assertTrue(key.startsWith("users/10/originals/"), "Khoá R2 phải nằm trong thư mục của chủ sở hữu: " + key);
        Assertions.assertFalse(key.contains("bai-giang"), "Khoá R2 không được chứa tên tệp gốc: " + key);
    }
}
