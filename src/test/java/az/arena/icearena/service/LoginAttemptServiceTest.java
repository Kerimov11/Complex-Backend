package az.arena.icearena.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import az.arena.icearena.exception.TooManyRequestsException;
import org.junit.jupiter.api.Test;

class LoginAttemptServiceTest {

    private final LoginAttemptService service = new LoginAttemptService();

    @Test
    void locksTheUsernameAfterTooManyFailures() {
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES; i++) {
            assertDoesNotThrow(() -> service.assertNotLocked("Victim"));
            service.recordFailure("Victim");
        }

        // böyük-kiçik hərf və boşluq fərqi bloku aşmağa imkan verməməlidir
        assertThrows(TooManyRequestsException.class, () -> service.assertNotLocked("victim"));
        assertThrows(TooManyRequestsException.class, () -> service.assertNotLocked("  VICTIM "));
    }

    @Test
    void otherUsersAreNotAffected() {
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES; i++) {
            service.recordFailure("victim");
        }

        assertDoesNotThrow(() -> service.assertNotLocked("someone-else"));
    }

    @Test
    void successfulLoginResetsTheCounter() {
        for (int i = 0; i < LoginAttemptService.MAX_FAILURES - 1; i++) {
            service.recordFailure("alice");
        }
        service.recordSuccess("alice");
        service.recordFailure("alice");

        assertDoesNotThrow(() -> service.assertNotLocked("alice"));
    }
}
