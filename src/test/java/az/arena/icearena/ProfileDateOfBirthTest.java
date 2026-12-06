package az.arena.icearena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import az.arena.icearena.controller.client.CustomerProfileController;
import az.arena.icearena.dto.customer.UpdateCustomerProfileRequest;
import az.arena.icearena.entity.Role;
import az.arena.icearena.entity.RoleName;
import az.arena.icearena.entity.User;
import az.arena.icearena.exception.BadRequestException;
import az.arena.icearena.repository.RoleRepository;
import az.arena.icearena.repository.UserRepository;
import java.security.Principal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.transaction.annotation.Transactional;

/** Profil vasitəsilə doğum tarixinin dəyişdirilməsi 18+ qaydasını dolanmamalıdır. */
@SpringBootTest
@Transactional
@WithMockUser
class ProfileDateOfBirthTest {

    @Autowired
    private CustomerProfileController controller;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RoleRepository roleRepository;

    @Test
    void existingDateOfBirthCannotBeChangedThroughProfile() {
        LocalDate original = LocalDate.now().minusYears(15);
        User user = createUser("dob-locked", original);

        BadRequestException ex = assertThrows(BadRequestException.class,
                () -> controller.updateProfile(
                        request(user, LocalDate.now().minusYears(30)), principal(user)));

        assertEquals("Doğum tarixi artıq qeyd edilib və dəyişdirilə bilməz.", ex.getMessage());
        assertEquals(original,
                userRepository.findById(user.getId()).orElseThrow().getDateOfBirth());
    }

    @Test
    void resendingTheSameDateOfBirthIsAccepted() {
        LocalDate original = LocalDate.now().minusYears(25);
        User user = createUser("dob-same", original);

        controller.updateProfile(request(user, original), principal(user));

        assertEquals(original,
                userRepository.findById(user.getId()).orElseThrow().getDateOfBirth());
    }

    @Test
    void missingDateOfBirthCanBeSetOnceButNotChangedAfterwards() {
        User user = createUser("dob-first", null);
        LocalDate first = LocalDate.now().minusYears(20);

        controller.updateProfile(request(user, first), principal(user));
        assertEquals(first,
                userRepository.findById(user.getId()).orElseThrow().getDateOfBirth());

        assertThrows(BadRequestException.class, () -> controller.updateProfile(
                request(user, LocalDate.now().minusYears(40)), principal(user)));
    }

    @Test
    void futureOrAbsurdDateOfBirthIsRejectedWhenFirstSet() {
        User user = createUser("dob-invalid", null);

        assertThrows(BadRequestException.class, () -> controller.updateProfile(
                request(user, LocalDate.now().plusDays(1)), principal(user)));
        assertThrows(BadRequestException.class, () -> controller.updateProfile(
                request(user, LocalDate.now().minusYears(200)), principal(user)));
    }

    private UpdateCustomerProfileRequest request(User user, LocalDate dob) {
        return UpdateCustomerProfileRequest.builder()
                .firstName(user.getFirstName())
                .lastName(user.getLastName())
                .email(user.getEmail())
                .phoneNumber(user.getPhoneNumber())
                .dateOfBirth(dob)
                .build();
    }

    private Principal principal(User user) {
        return user::getUsername;
    }

    private User createUser(String name, LocalDate dob) {
        Role role = roleRepository.findByName(RoleName.ROLE_USER).orElseThrow();
        Set<Role> roles = new HashSet<>();
        roles.add(role);
        return userRepository.saveAndFlush(User.builder()
                .username(name)
                .email(name + "@example.com")
                .password("x")
                .firstName("Test")
                .lastName("User")
                .dateOfBirth(dob)
                .roles(roles)
                .build());
    }
}
