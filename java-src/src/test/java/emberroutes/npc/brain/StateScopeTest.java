package emberroutes.npc.brain;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StateScopeTest {
    @Test
    void cleanupDeferredDuringCloseStillRunsBeforeOlderCleanups() {
        List<String> log = new ArrayList<>();
        StateScope scope = new StateScope();
        scope.defer(() -> log.add("old"));
        scope.defer(() -> {
            log.add("outer");
            scope.defer(() -> log.add("late"));
        });

        scope.close();

        assertEquals(List.of("outer", "late", "old"), log);
        assertTrue(scope.isClosed());
        assertEquals(0, scope.size());
    }

    @Test
    void transferDuringCloseMovesRemainingCleanupsWithoutReRunningCurrent() {
        List<String> log = new ArrayList<>();
        StateScope scope = new StateScope();
        StateScope target = new StateScope();
        scope.defer(() -> log.add("a"));
        scope.defer(() -> log.add("b"));
        scope.defer(() -> {
            log.add("xfer");
            scope.transferTo(target);
        });

        assertDoesNotThrow(scope::close);
        assertEquals(List.of("xfer"), log);

        target.close();
        assertEquals(List.of("xfer", "b", "a"), log);
    }

    @Test
    void transferIntoClosingScopeStillRunsTransferredCleanups() {
        List<String> log = new ArrayList<>();
        StateScope scope = new StateScope();
        StateScope other = new StateScope();
        other.defer(() -> log.add("moved"));
        scope.defer(() -> log.add("old"));
        scope.defer(() -> other.transferTo(scope));

        scope.close();

        assertEquals(List.of("moved", "old"), log);
        assertTrue(other.isClosed());
    }

    @Test
    void healthyLifoNestedCloseAndDeferAfterCloseUnchanged() {
        List<String> log = new ArrayList<>();
        StateScope scope = new StateScope();
        scope.defer(() -> log.add("first"));
        scope.defer(() -> {
            log.add("second");
            scope.close();
        });

        scope.close();
        scope.defer(() -> log.add("after-close"));
        scope.close();

        assertEquals(List.of("second", "first", "after-close"), log);
    }
}
