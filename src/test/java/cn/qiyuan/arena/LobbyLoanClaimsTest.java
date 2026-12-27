package cn.qiyuan.arena;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LobbyLoanClaimsTest {
    @Test void oneHolderAndOwnerCanHaveOnlyOneOutstandingLoan() {
        var claims = new LobbyLoanClaims();
        UUID holder = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID secondHolder = UUID.randomUUID();
        UUID secondOwner = UUID.randomUUID();

        assertTrue(claims.claim(holder, owner));
        assertFalse(claims.claim(holder, secondOwner));
        assertFalse(claims.claim(secondHolder, owner));
        assertTrue(claims.borrowing(holder));
        assertTrue(claims.ownerUnavailable(owner));

        claims.releaseHolder(holder);

        assertFalse(claims.borrowing(holder));
        assertTrue(claims.ownerUnavailable(owner));
        assertTrue(claims.claim(holder, secondOwner));
        assertFalse(claims.claim(secondHolder, owner));

        claims.finishOwner(owner);

        assertFalse(claims.ownerUnavailable(owner));
        assertTrue(claims.claim(secondHolder, owner));
        assertTrue(claims.borrowing(holder));
        assertTrue(claims.ownerUnavailable(secondOwner));
    }

    @Test void failedSetupCanReleaseBothSidesWithoutUnlockingAnotherClaim() {
        var claims = new LobbyLoanClaims();
        UUID holder = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID otherOwner = UUID.randomUUID();

        assertTrue(claims.claim(holder, owner));
        assertTrue(claims.claim(UUID.randomUUID(), otherOwner));
        claims.cancel(holder, owner);

        assertFalse(claims.borrowing(holder));
        assertFalse(claims.ownerUnavailable(owner));
        assertTrue(claims.ownerUnavailable(otherOwner));
        assertFalse(claims.claim(holder, holder));
        assertTrue(claims.claim(holder, owner));
    }

    @Test void staleHolderCleanupCannotReleaseAReplacementLoan() {
        var claims = new LobbyLoanClaims();
        UUID previousHolder = UUID.randomUUID();
        UUID currentHolder = UUID.randomUUID();
        UUID owner = UUID.randomUUID();

        assertTrue(claims.claim(previousHolder, owner));
        claims.releaseHolder(previousHolder);
        assertFalse(claims.claim(currentHolder, owner));
        claims.finishOwner(owner);
        assertTrue(claims.claim(currentHolder, owner));

        claims.cancel(previousHolder, owner);
        claims.releaseHolder(previousHolder);

        assertTrue(claims.borrowing(currentHolder));
        assertTrue(claims.ownerUnavailable(owner));
    }
}
