package se.iths.armin.projectmanagerapi.security;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import se.iths.armin.projectmanagerapi.entity.AppUser;
import se.iths.armin.projectmanagerapi.repository.AppUserRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "JWT_ISSUER=test")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class JwtUserIdentityIntegrationTest {

    private static final String PASSWORD = "TestPassword123!";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AppUserRepository appUserRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtDecoder jwtDecoder;

    @Autowired
    private EntityManager entityManager;

    @Test
    void login_WhenValidCredentials_ShouldUseUserIdAsJwtAndResponseSubject() throws Exception {
        AppUser user = createUser("original@example.com", "Original");

        String accessToken = login(user);

        assertEquals(user.getUserid().toString(), jwtDecoder.decode(accessToken).getSubject());
    }

    @Test
    void updateProfile_WhenEmailChanges_ShouldAcceptSameTokenForSameUser() throws Exception {
        AppUser user = createUser("original@example.com", "Original");
        Long userId = user.getUserid();
        String accessToken = login(user);

        updateProfile(userId, accessToken, "changed@example.com", "Original")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("changed@example.com"));
        flushAndClear();

        updateProfile(userId, accessToken, "changed@example.com", "Updated")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstname").value("Updated"));
        flushAndClear();

        AppUser updatedUser = appUserRepository.findById(userId).orElseThrow();
        assertEquals("changed@example.com", updatedUser.getEmail());
        assertEquals("Updated", updatedUser.getFirstname());
    }

    @Test
    void updateProfile_WhenOldEmailIsReused_ShouldKeepTokenBoundToOriginalUser() throws Exception {
        AppUser originalUser = createUser("original@example.com", "Original");
        Long originalUserId = originalUser.getUserid();
        String accessToken = login(originalUser);

        updateProfile(originalUserId, accessToken, "changed@example.com", "Original")
                .andExpect(status().isOk());
        flushAndClear();

        AppUser otherUser = createUser("original@example.com", "Other");
        Long otherUserId = otherUser.getUserid();
        assertNotEquals(originalUserId, otherUserId);
        flushAndClear();

        updateProfile(originalUserId, accessToken, "changed@example.com", "Updated")
                .andExpect(status().isOk());

        updateProfile(otherUserId, accessToken, "original@example.com", "Unauthorized")
                .andExpect(status().isForbidden());
        flushAndClear();

        AppUser reloadedOriginal = appUserRepository.findById(originalUserId).orElseThrow();
        AppUser reloadedOther = appUserRepository.findById(otherUserId).orElseThrow();
        assertEquals("changed@example.com", reloadedOriginal.getEmail());
        assertEquals("Updated", reloadedOriginal.getFirstname());
        assertEquals("original@example.com", reloadedOther.getEmail());
        assertEquals("Other", reloadedOther.getFirstname());
    }

    private AppUser createUser(String email, String firstname) {
        AppUser user = new AppUser();
        user.setEmail(email);
        user.setFirstname(firstname);
        user.setLastname("Testsson");
        user.setPassword(passwordEncoder.encode(PASSWORD));
        return appUserRepository.saveAndFlush(user);
    }

    private String login(AppUser user) throws Exception {
        MvcResult result = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "email": "%s",
                                  "password": "%s"
                                }
                                """.formatted(user.getEmail(), PASSWORD)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value(user.getUserid().toString()))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_EMPLOYEE"))
                .andReturn();

        return JsonPath.read(result.getResponse().getContentAsString(), "$.accessToken");
    }

    private ResultActions updateProfile(Long userId, String accessToken,
                                        String email, String firstname) throws Exception {
        return mockMvc.perform(put("/users/{id}", userId)
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {
                          "email": "%s",
                          "firstname": "%s",
                          "lastname": "Testsson"
                        }
                        """.formatted(email, firstname)));
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
