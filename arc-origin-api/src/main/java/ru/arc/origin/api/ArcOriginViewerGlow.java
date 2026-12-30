package ru.arc.origin.api;

import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/** Host-owned, viewer-specific highlights. Calls and figure callbacks run on Paper's main thread. */
public interface ArcOriginViewerGlow {
    void setDisplayGlowingFor(Display display, Player viewer, boolean glowing);

    /** A null viewer requests the legacy entity-wide glow fallback. */
    void setEntityGlowingFor(LivingEntity entity, Player viewer, boolean glowing);

    /** A stable source owns only its own request for this viewer and native entity instance. */
    default void setEntityGlowingFor(LivingEntity entity, Player viewer, boolean glowing, String source) {
        setEntityGlowingFor(entity, viewer, glowing);
    }

    /** Withdraw this source's requests and observe the native restorations accepted so far. */
    default CompletableFuture<Void> clearEntityGlow(String source) {
        return CompletableFuture.completedFuture(null);
    }

    /**
     * Divert highlights to the figure replacing this actor for one viewer. The host reports the
     * current selection on bind and subsequent changes. Close once the native actor is restored.
     * An old lease cannot detach a newer figure.
     */
    default AutoCloseable bindFigure(LivingEntity entity, Player viewer, Consumer<Boolean> outline) {
        return () -> {};
    }
}
