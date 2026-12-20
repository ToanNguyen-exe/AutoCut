package com.autocut.controller;

import com.autocut.entity.SystemRoleEntity;
import com.autocut.entity.UserEntity;
import com.autocut.repository.SystemRoleRepository;
import com.autocut.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F51 + F02 AD-5: endpoint highlight phải đòi đăng nhập ngay tại filter chain.
 *
 * <p>Trước khi vá: {@code /api/v1/videos/{id}/highlights} không có dòng nào trong
 * {@code SecurityConfig} nên rơi vào {@code anyRequest().permitAll()}. Controller
 * vẫn chặn ở tầng service (trả 404), nhưng request ẩn danh không bị 401 và cả hàng
 * rào chỉ nằm ở đúng một dòng trong service.
 *
 * <p>Test cũ {@code HighlightControllerSecurityTest} dùng Mockito, gọi thẳng method
 * của controller nên không đi qua filter chain — vì vậy không bắt được lỗi này.
 */
@SpringBootTest
class HighlightSecurityHttpTest {

    private static final Set<String> SYSTEM_ROLES = Set.of("ADMIN", "INSTRUCTOR", "EDITOR", "VIEWER");

    @Autowired private WebApplicationContext context;
    @Autowired private UserRepository userRepository;
    @Autowired private SystemRoleRepository systemRoleRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private final ObjectMapper om = new ObjectMapper();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();
        clean();
    }

    @AfterEach
    void tearDown() { clean(); }

    private void clean() {
        userRepository.deleteAll();
        List<SystemRoleEntity> extras = systemRoleRepository.findAll().stream()
                .filter(r -> !SYSTEM_ROLES.contains(r.getCode())).toList();
        if (!extras.isEmpty()) systemRoleRepository.deleteAll(extras);
    }

    private UserEntity mk(String email, String role, String pw) {
        UserEntity u = new UserEntity(email, passwordEncoder.encode(pw), email, role);
        u.setIsActive(true);
        u.setMustChangePassword(false);
        return userRepository.save(u);
    }

    private String login(String email, String pw) throws Exception {
        MvcResult r = mvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"" + email + "\",\"password\":\"" + pw + "\"}"))
                .andExpect(status().isOk()).andReturn();
        return om.readTree(r.getResponse().getContentAsString()).get("access_token").asText();
    }

    @Test
    @DisplayName("Ẩn danh gọi 5 endpoint highlight đều nhận 401, không phải 404")
    void anonymousGets401OnAllHighlightEndpoints() throws Exception {
        long videoId = 424242L;
        String base = "/api/v1/videos/" + videoId + "/highlights";

        assert401(HttpMethod.GET, base, null);
        assert401(HttpMethod.POST, base + "/generate", "{}");
        assert401(HttpMethod.POST, base, "{\"title\":\"x\",\"startSec\":0,\"endSec\":5}");
        assert401(HttpMethod.PATCH, base + "/1", "{\"selected\":true}");
        assert401(HttpMethod.DELETE, base + "/1", null);
        assert401(HttpMethod.POST, base + "/export", "{}");
    }

    private void assert401(HttpMethod method, String path, String body) throws Exception {
        var req = request(method, path);
        if (body != null) {
            req = req.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        int status = mvc.perform(req).andReturn().getResponse().getStatus();
        Assertions.assertEquals(401, status,
                method + " " + path + " phải trả 401 cho request ẩn danh (đang trả " + status + ")");
    }

    @Test
    @DisplayName("Đã đăng nhập nhưng không có quyền: không phải 401 nữa")
    void authenticatedUserPassesAuthGate() throws Exception {
        String email = "hl_" + UUID.randomUUID() + "@autocut.ai";
        mk(email, "INSTRUCTOR", "Pass123456");
        String token = login(email, "Pass123456");

        int status = mvc.perform(request(HttpMethod.GET,
                        "/api/v1/videos/424242/highlights")
                        .header("Authorization", "Bearer " + token))
                .andReturn().getResponse().getStatus();

        // Video không tồn tại -> 404, KHÔNG phải 401: chứng tỏ đã qua cửa xác thực.
        Assertions.assertEquals(404, status,
                "Người đã đăng nhập phải qua được cửa xác thực, rồi mới 404 vì video không có");
    }
}
