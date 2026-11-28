package mod.cdv.tnpc.entity.ai;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Local player-alert state. Unloading the NPC discards any unsent notice. */
public final class PlayerAlertMemory {
    public record Notice(Vec3 origin, long observedAt, @Nullable Vec3 destination) {
        public Notice(Vec3 origin, long observedAt) {
            this(origin, observedAt, null);
        }
    }
    public record Focus(Vec3 lookAt, @Nullable Vec3 destination, long observedAt, long expiresAt) {}

    private Focus focus;
    private Focus lastSighting;
    private Notice pendingNotice;
    private long sendAt;
    private long directIncidentUntil;

    @Nullable
    public Focus focus(long now) {
        return focus != null && now < focus.expiresAt() ? focus : null;
    }

    public void sawPlayer(Vec3 feet, Vec3 eyes, long now, int duration) {
        lastSighting = new Focus(eyes, feet, now, now + duration);
    }

    public void lostPlayer(long now, int duration) {
        if (lastSighting != null) {
            focus = new Focus(lastSighting.lookAt(), lastSighting.destination(), lastSighting.observedAt(), now + duration);
        }
        lastSighting = null;
    }

    public boolean hasRecentDirectHit(long now) {
        return now < directIncidentUntil;
    }

    public boolean tookDamage(Notice notice, long now, int duration) {
        boolean startNotice = !hasRecentDirectHit(now) && pendingNotice == null;
        directIncidentUntil = now + duration;
        rememberNotice(notice, now, duration);
        if (pendingNotice != null) pendingNotice = notice;
        return startNotice;
    }

    public void rememberNotice(Notice notice, long now, int duration) {
        if (focus(now) == null || notice.observedAt() >= focus.observedAt()) {
            focus = new Focus(notice.origin(), notice.destination(), notice.observedAt(), now + duration);
        }
    }

    public boolean updatePendingNotice(Notice notice) {
        if (pendingNotice == null) return false;
        if (notice.observedAt() >= pendingNotice.observedAt()) pendingNotice = notice;
        return true;
    }

    public void schedule(Notice notice, long now, double distance) {
        // A transferred notice must not reset or replace an alert already waiting to go out.
        if (pendingNotice != null) return;
        pendingNotice = notice;
        sendAt = now + (long) Math.ceil(distance * 6.0);
    }

    @Nullable
    public Notice takeDueNotice(long now) {
        if (pendingNotice == null || now < sendAt) return null;
        Notice notice = pendingNotice;
        pendingNotice = null;
        return notice;
    }
}
