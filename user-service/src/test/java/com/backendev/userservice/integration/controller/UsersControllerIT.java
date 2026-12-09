package com.backendev.userservice.integration.controller;

import com.backendev.userservice.integration.PostgresIntegrationSupport;
import com.backendev.userservice.messaging.UserEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import com.backendev.userservice.dto.AuthRequest;
import com.backendev.userservice.dto.UserProfileDTO;
import com.backendev.userservice.dto.UserRegistrationRequest;
import com.backendev.userservice.dto.UserRegistrationResponse;
import com.backendev.userservice.entity.Roles;
import com.backendev.userservice.entity.Users;
import com.backendev.userservice.repository.UsersRepository;
import com.backendev.userservice.security.AppUserDetails;
import com.backendev.userservice.service.UsersService;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Set;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class UsersControllerIT extends PostgresIntegrationSupport {

    @MockitoBean
    private UserEventPublisher isolatedEventPublisher;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UsersService usersService;

    @Autowired
    private UsersRepository usersRepository;

    private final JsonMapper objectMapper = JsonMapper.builder().build();
    private static final String BASE_URL = "/api/v1/users";

    @BeforeEach
    void setUp() {
        usersRepository.deleteAll();
    }

    @Test
    void testRegisterUser_Success() throws Exception {
        UserRegistrationRequest request = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("john@example.com")
                .password("password123")
                .phone("1234567890")
                .roles(Set.of("ROLE_USER"))
                .build();

        mockMvc.perform(post(BASE_URL + "/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("john@example.com"))
                .andExpect(jsonPath("$.firstName").value("John"));
    }

    @Test
    void testRegisterUser_InvalidEmail() throws Exception {
        UserRegistrationRequest request = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("invalid-email")
                .password("password123")
                .phone("1234567890")
                .build();

        mockMvc.perform(post(BASE_URL + "/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testLogin_Success() throws Exception {
        UserRegistrationRequest regRequest = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("john@example.com")
                .password("password123")
                .phone("1234567890")
                .roles(Set.of("ROLE_USER"))
                .build();
        usersService.registerUser(regRequest);

        AuthRequest loginRequest = new AuthRequest("john@example.com", "password123");

        mockMvc.perform(post(BASE_URL + "/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(loginRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("john@example.com"))
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty());
    }

    @Test
    void testLogin_InvalidCredentials() throws Exception {
        AuthRequest request = new AuthRequest("john@example.com", "wrongpassword");

        mockMvc.perform(post(BASE_URL + "/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void testGetUserProfile_Success() throws Exception {
        UserRegistrationRequest regRequest = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("john@example.com")
                .password("password123")
                .phone("1234567890")
                .roles(Set.of("ROLE_USER"))
                .build();
        UserRegistrationResponse registered = usersService.registerUser(regRequest);
        Long userId = registered.getId();

        mockMvc.perform(get(BASE_URL + "/" + userId)
                        .with(authentication(createMockAuthentication(userId, "john@example.com"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value("john@example.com"))
                .andExpect(jsonPath("$.firstName").value("John"));
    }

    @Test
    void testGetUserProfile_AccessDenied() throws Exception {
        UserRegistrationRequest regRequest = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("john@example.com")
                .password("password123")
                .phone("1234567890")
                .roles(Set.of("ROLE_USER"))
                .build();
        UserRegistrationResponse registered = usersService.registerUser(regRequest);
        Long userId = registered.getId();

        mockMvc.perform(get(BASE_URL + "/" + (userId + 1))
                        .with(authentication(createMockAuthentication(userId, "john@example.com"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void testUpdateUserProfile_Success() throws Exception {
        UserRegistrationRequest regRequest = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("john@example.com")
                .password("password123")
                .phone("1234567890")
                .roles(Set.of("ROLE_USER"))
                .build();
        UserRegistrationResponse registered = usersService.registerUser(regRequest);
        Long userId = registered.getId();

        UserProfileDTO updateRequest = new UserProfileDTO("John", "Doe Updated", "9876543210");

        mockMvc.perform(put(BASE_URL + "/" + userId)
                        .with(authentication(createMockAuthentication(userId, "john@example.com")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lastName").value("Doe Updated"));
    }

    @Test
    void testUpdateUserProfile_AccessDenied() throws Exception {
        // Register user with ID 1
        UserRegistrationRequest regRequest = UserRegistrationRequest.builder()
                .firstName("John")
                .lastName("Doe")
                .email("john@example.com")
                .password("password123")
                .phone("1234567890")
                .roles(Set.of("ROLE_USER"))
                .build();
        UserRegistrationResponse registered = usersService.registerUser(regRequest);
        Long userId = registered.getId();

        UserProfileDTO updateRequest = new UserProfileDTO("Jane", "Doe", "9876543210");

        mockMvc.perform(put(BASE_URL + "/" + (userId + 1))
                        .with(authentication(createMockAuthentication(userId, "john@example.com")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isForbidden());
    }

    @Test
    void testAccessAll() throws Exception {
        mockMvc.perform(get(BASE_URL + "/accessAll"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("This endpoint can be accessed by all the users!")));
    }

    @Test
    void registrationWithoutRolesUsesServerDefault() throws Exception {
        UserRegistrationRequest request = new UserRegistrationRequest("Jane", "Doe", "jane@example.com",
                "password123", "1234567890", null);
        mockMvc.perform(post(BASE_URL + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles[0]").value("ROLE_USER"));
    }

    @Test
    void registrationCannotGrantAdministratorRole() throws Exception {
        UserRegistrationRequest request = new UserRegistrationRequest("Jane", "Doe", "jane@example.com",
                "password123", "1234567890", Set.of("ROLE_USER", "ROLE_ADMIN"));
        mockMvc.perform(post(BASE_URL + "/register").contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());
        org.assertj.core.api.Assertions.assertThat(usersRepository.findByEmail("jane@example.com")).isEmpty();
    }

    private Authentication createMockAuthentication(Long userId, String email) {
        Roles userRole = new Roles();
        userRole.setName("ROLE_USER");

        Users mockUser = new Users();
        mockUser.setId(userId);
        mockUser.setEmail(email);
        mockUser.setPassword("password");
        mockUser.setRoles(Set.of(userRole));

        AppUserDetails userDetails = new AppUserDetails(mockUser);
        return new UsernamePasswordAuthenticationToken(userDetails, null, userDetails.getAuthorities());
    }
}
