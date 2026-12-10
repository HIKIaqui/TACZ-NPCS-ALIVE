package mod.cdv.tnpc.entity.ai;

import java.util.UUID;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** Local positional-alert state. Unloading the NPC discards any unsent notice. */
public final class PlayerAlertMemory {
    public record Notice(Vec3 origin, long observedAt, @Nullable Vec3 destination, @Nullable String assaultedFaction) {
        public Notice(Vec3 origin, long observedAt, @Nullable Vec3 destination) {
            this(origin, observedAt, destination, null);
        }

        public Notice(Vec3 origin, long observedAt) {
            this(origin, observedAt, null);
        }
    }
    public record Focus(Vec3 lookAt, @Nullable Vec3 destination, long observedAt, long expiresAt,
                        @Nullable String assaultedFaction) {
        public Focus(Vec3 lookAt, @Nullable Vec3 destination, long observedAt, long expiresAt) {
            this(lookAt, destination, observedAt, expiresAt, null);
        }
    }

    private Focus focus;
    private Vec3 lastSeenFeet;
    private double lastSeenEyeX, lastSeenEyeY, lastSeenEyeZ;
    private long lastSeenAt;
    private Focus lostVisualFocus;
    private Focus identifiedFocus;
    private Focus gunshotFocus;
    private UUID gunshotShooter;
    private Notice pendingNotice;
    private long sendAt;
    private long directIncidentUntil;

    @Nullable
    public Focus focus(long now) {
        return focus != null && now < focus.expiresAt() ? focus : null;
    }

    @Nullable
    public Focus gunshotFocus(long now) {
        return gunshotFocus != null && now < gunshotFocus.expiresAt() ? gunshotFocus : null;
    }

    public void rememberGunshot(Notice notice, Vec3 groundHint, UUID shooter, long now, int duration) {
        Focus planned = gunshotFocus(now);
        if (planned != null && shooter.equals(gunshotShooter)
            && planned.lookAt().distanceToSqr(notice.origin()) <= 4.0) return; // Repeated shots from one spot keep the path.
        gunshotFocus = new Focus(notice.origin(), groundHint, notice.observedAt(), now + duration);
        gunshotShooter = shooter;
    }

    public void confirmGunshotShooter(UUID visible) {
        if (visible.equals(gunshotShooter)) finishGunshotSearch(gunshotFocus);
    }

    public void finishGunshotSearch(Focus completed) {
        if (completed == gunshotFocus) {
            gunshotFocus = null;
            gunshotShooter = null;
        }
    }

    @Nullable
    public Focus unidentifiedAggression(long now) {
        Focus current = focus(now);
        return current != null && current.assaultedFaction() != null && current != identifiedFocus ? current : null;
    }

    public void identified(Focus clue) {
        identifiedFocus = clue;
    }

    public void sawPlayer(Vec3 feet, Vec3 eyes, long now, int duration) {
        sawPlayer(feet, eyes.y, now);
        lastSeenEyeX = eyes.x;
        lastSeenEyeZ = eyes.z;
    }

    public void sawPlayer(Vec3 feet, double eyeY, long now) {
        lostVisualFocus = null;
        lastSeenFeet = feet;
        lastSeenEyeX = feet.x;
        lastSeenEyeY = eyeY;
        lastSeenEyeZ = feet.z;
        lastSeenAt = now;
    }

    public void lostPlayer(long now, int duration) {
        if (lastSeenFeet != null) {
            Vec3 eyes = new Vec3(lastSeenEyeX, lastSeenEyeY, lastSeenEyeZ);
            lostVisualFocus = new Focus(eyes, lastSeenFeet, lastSeenAt, now + duration);
            focus = lostVisualFocus;
        }
        lastSeenFeet = null;
    }

    @Nullable
    public Focus lostVisualFocus(long now) {
        return lostVisualFocus != null && now < lostVisualFocus.expiresAt() ? lostVisualFocus : null;
    }

    public boolean hasRecentDirectHit(long now) {
        return now < directIncidentUntil;
    }

    public boolean tookDamage(Notice notice, long now, int duration) {
        boolean startNotice = !hasRecentDirectHit(now) && pendingNotice == null;
        directIncidentUntil = now + duration;
        rememberNotice(notice, now, duration);
        updatePendingNotice(notice);
        return startNotice;
    }

    public void rememberNotice(Notice notice, long now, int duration) {
        if (focus(now) == null || notice.observedAt() >= focus.observedAt()) {
            focus = new Focus(notice.origin(), notice.destination(), notice.observedAt(), now + duration, notice.assaultedFaction());
        }
    }

    public boolean updatePendingNotice(Notice notice) {
        if (pendingNotice == null) return false;
        if (notice.observedAt() >= pendingNotice.observedAt()) pendingNotice = notice;
        return true;
    }

    public void schedule(Notice notice, long now, long delayTicks) {
        // A transferred notice must not reset or replace an alert already waiting to go out.
        if (pendingNotice != null) return;
        pendingNotice = notice;
        sendAt = now + delayTicks;
    }

    @Nullable
    public Notice takeDueNotice(long now) {
        if (pendingNotice == null || now < sendAt) return null;
        Notice notice = pendingNotice;
        pendingNotice = null;
        return notice;
    }
}
