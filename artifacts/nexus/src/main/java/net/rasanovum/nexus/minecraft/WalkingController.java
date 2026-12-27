package net.rasanovum.nexus.minecraft;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
//? if >=26.1 {
/*import net.rasanovum.rosetta.client.ClientInputCompat;
*///?}
import net.rasanovum.rosetta.util.ClientCompat;
import net.rasanovum.rosetta.util.EntityCompat;

public final class WalkingController {
    private static final double PITCH_SAMPLE_RADIUS = 12.0;
    private static final double MIN_FORWARD_PROGRESS = 0.25;
    private static final double CORNER_BISECTOR_RADIUS_SQ = 9.0;
    private static final double HAIRPIN_BISECTOR_LEN_SQ = 0.25;
    private static final float SPRINT_MAX_YAW_ERROR = 35.0f;
    private static final float MOVE_MAX_YAW_ERROR = 65.0f;
    private static final float MAX_FREELOOK_YAW = 90.0f;
    private static final int RECOVERY_TICKS = 8;
    private static final int COLLISION_RECOVERY_TICKS = 3;
    private static final int JUMP_RETRY_TICKS = 10;
    private static final int WALK_BLOCKED_TICKS = 80;
    private static final int MOUNT_BLOCKED_TICKS = 60;
    private static final Map<ResourceLocation, Consumer<Component>> FEEDBACK = new ConcurrentHashMap<>();
    private static Session session;

    public static void feedback(ResourceLocation owner, Consumer<Component> sink) {
        FEEDBACK.put(owner, sink);
    }

    public static void startWalking(ResourceLocation ownerId, List<BlockPos> path, Component message) {
        startWalking(ownerId, path, message, "");
    }

    public static void startWalking(
            ResourceLocation ownerId, List<BlockPos> path, Component message, String destination) {
        if (path == null || path.isEmpty() || Minecraft.getInstance().player == null) return;
        stopWalking();
        session = new Session(ownerId, path, message, destination);
    }

    public static void stopWalking() {
        if (session == null) return;
        Session previous = session;
        session = null;
        Minecraft mc = Minecraft.getInstance();
        mc.options.pauseOnLostFocus = previous.wasPauseOnLostFocus;
        ClientCompat.setAutoJump(mc.options, previous.wasAutoJump);
        if (mc.player != null) {
            WalkingMount.unequip(mc.player, previous.mount, previous.previousSlot);
            EntityCompat.displayClientMessage(mc.player, Component.empty(), true);
        }
    }

    static float[] movementInput(LocalPlayer player) {
        return session.movementInput(player);
    }

    public static boolean isWalking() { return session != null && !session.isAligning; }

    public static boolean shouldSprint() { return session == null || session.canSprint(Minecraft.getInstance().player); }

    static boolean takeRecoveryJump(LocalPlayer player) {
        return isWalking() && session.takeRecoveryJump(player);
    }

    public static boolean isActive() { return session != null; }

    public static void onClientTick() {
        if (session != null) session.tick();
    }

    public static void onRenderTick(float partialTicks) {
        if (session != null) session.render();
    }

    private static final class Session {
        private final ResourceLocation owner;
        private final Component driftMessage;
        private final String destination;
        private final List<BlockPos> activePath;
        private final double[] remainingFrom;
        private final boolean wasAutoJump;
        private final boolean wasPauseOnLostFocus;
        private final Entity mount;
        private final int previousSlot;
        private final float[] moveScratch = new float[2];
        private String lastDistanceText;
        private int statusRefreshTicks;
        private Vec3 progressOrigin;
        private double bestTargetDistance = Double.POSITIVE_INFINITY;
        private int stalledTicks;
        private int jumpCooldown;
        private int currentIndex;
        private boolean isAligning = true;
        private boolean shouldSprint = true;
        private boolean tightTurn;
        private boolean wasSprintKeyDown;
        private boolean cameraRelativeInput = true;
        private boolean hasInjectedInput;
        private float lastInjectedForward;
        private float lastInjectedLeft;
        private float viewYaw;
        private float viewPitch;
        private float guideYaw;
        private float guidePitch;
        private float lastTargetYaw;
        private float lastTargetPitch;
        private long lastRotationTimeNano;
        private long lastRenderTimeNano;

        Session(ResourceLocation owner, List<BlockPos> path, Component message, String destination) {
            this.owner = owner;
            driftMessage = message;
            this.destination = destination == null ? "" : destination.trim();
            activePath = new ArrayList<>(path);
            remainingFrom = new double[activePath.size()];
            for (int i = activePath.size() - 2; i >= 0; i--) {
                remainingFrom[i] = remainingFrom[i + 1] + pathPoint(i).distanceTo(pathPoint(i + 1));
            }
            Minecraft mc = Minecraft.getInstance();
            mount = mc.player.getVehicle();
            previousSlot = WalkingMount.equip(mc.player);
            wasAutoJump = ClientCompat.autoJump(mc.options);
            wasPauseOnLostFocus = mc.options.pauseOnLostFocus;
            mc.options.pauseOnLostFocus = false;
            if (WalkingMount.usesTurnInputs(mount)) {
                beginMoving(mc.options);
            }
            syncView(mc, mc.player);
            guideYaw = WalkingMount.usesTurnInputs(mount) ? mount.getYRot() : viewYaw;
            guidePitch = viewPitch;
            lastTargetYaw = guideYaw;
            progressOrigin = mount == null ? mc.player.position() : mount.position();
            aimYaw(progressOrigin, pathPoint(0));
            lastTargetPitch = pathPitch(progressOrigin);
            long now = System.nanoTime();
            lastRotationTimeNano = now;
            lastRenderTimeNano = now;
        }

        void tick() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null || !player.isAlive()
                    || player.getVehicle() != mount
                    || mc.options.keyLeft.isDown()
                    || mc.options.keyRight.isDown()
                    || mc.options.keyUp.isDown()
                    || mc.options.keyDown.isDown()
                    || mc.options.keyJump.isDown()
                    || mc.options.keyShift.isDown()) {
                stopWalking();
                return;
            }
            if (mc.isPaused()) {
                lastRotationTimeNano = System.nanoTime();
                return;
            }
            if (hasInjectedInput) {
                hasInjectedInput = false;
                if (mount == null && !player.isUsingItem()
                        && Mth.degreesDifferenceAbs(viewYaw, player.getYRot()) > 5.0f) {
                    //? if >=26.1 {
                    /*float actualForward = ClientInputCompat.forward(player);
                    float actualLeft = ClientInputCompat.left(player);
                    *///?} else {
                    float actualForward = player.input.forwardImpulse;
                    float actualLeft = player.input.leftImpulse;
                    //?}
                    cameraRelativeInput = Math.abs(actualForward - lastInjectedForward) > 0.02f
                            || Math.abs(actualLeft - lastInjectedLeft) > 0.02f;
                }
            }

            Entity walker = mount == null ? player : mount;
            if (!WalkingMount.canSteer(player)) {
                finish(player, Component.translatable("message.nexus.cannot_steer"));
                return;
            }

            boolean isSprintDown = mc.options.keySprint.isDown();
            if (isSprintDown && !wasSprintKeyDown) shouldSprint = !shouldSprint;
            wasSprintKeyDown = isSprintDown;

            Vec3 targetVec = pathPoint(currentIndex);
            Vec3 playerPos = walker.position();
            double distSq = playerPos.distanceToSqr(targetVec);
            double horizDistSq = targetVec.subtract(playerPos).horizontalDistanceSqr();
            Vec3 previous = currentIndex == 0 ? targetVec : pathPoint(currentIndex - 1);
            if (!isAligning && getDistanceToSegment(playerPos, previous, targetVec) > 5.0) {
                finish(player, driftMessage);
                return;
            }

            boolean advanced = false;
            while (shouldAdvance(playerPos, previous, targetVec, horizDistSq)) {
                advanced = true;
                if (++currentIndex >= activePath.size()) {
                    if (!destination.isEmpty()) {
                        finish(player, Component.translatable("message.nexus.arrived", destination));
                    } else {
                        stopWalking();
                    }
                    return;
                }
                previous = targetVec;
                targetVec = pathPoint(currentIndex);
                distSq = playerPos.distanceToSqr(targetVec);
                horizDistSq = targetVec.subtract(playerPos).horizontalDistanceSqr();
            }

            if (jumpCooldown > 0) jumpCooldown--;
            if (isAligning || advanced || madeProgress(playerPos, targetVec)) {
                if (isAligning || advanced) bestTargetDistance = targetVec.subtract(playerPos).horizontalDistance();
                progressOrigin = playerPos;
                stalledTicks = 0;
            } else if (++stalledTicks >= (mount == null ? WALK_BLOCKED_TICKS : MOUNT_BLOCKED_TICKS)) {
                finish(player, Component.translatable("message.nexus.blocked"));
                return;
            }

            updateStatus(player, Math.sqrt(distSq) + remainingFrom[currentIndex]);

            Vec3 lookVec = targetVec;
            boolean climbingStep = mount == null && targetVec.y - playerPos.y > 0.75;
            if (!isRecovering(player) && !climbingStep && horizDistSq < 9.0 && currentIndex + 1 < activePath.size()) {
                Vec3 nextVec = pathPoint(currentIndex + 1);
                float progress = 1.0f - ((float) Math.sqrt(horizDistSq) / 3.0f);
                lookVec = targetVec.lerp(nextVec, progress * 0.5f);
            }

            aimYaw(playerPos, lookVec);
            lastTargetPitch = pathPitch(playerPos);
            float yawError = yawError(player);
            tightTurn = horizDistSq < 9.0 && yawError > 25.0f;

            if (isAligning && yawError < 5.0f) {
                beginMoving(mc.options);
            }
            if (!isAligning && mount == null) player.setSprinting(canSprint(player));

            long now = System.nanoTime();
            if (now - lastRenderTimeNano >= 100_000_000L) {
                stepRotation(player, now);
            }
        }

        private float yawError(LocalPlayer player) {
            float reference = WalkingMount.requiresLookSteering(mount) ? viewYaw : guideYaw;
            return Mth.degreesDifferenceAbs(reference, lastTargetYaw);
        }

        private float[] movementInput(LocalPlayer player) {
            if (WalkingMount.usesTurnInputs(mount)) {
                float error = Mth.wrapDegrees(lastTargetYaw - mount.getYRot());
                moveScratch[0] = Math.abs(error) <= 90.0f ? 1.0f : 0.0f;
                moveScratch[1] = error < -9.0f ? 1.0f : error > 9.0f ? -1.0f : 0.0f;
            } else if (WalkingMount.requiresLookSteering(mount)) {
                moveScratch[0] = yawError(player) <= MOVE_MAX_YAW_ERROR ? 1.0f : 0.0f;
                moveScratch[1] = 0.0f;
            } else {
                float referenceYaw = mount == null && cameraRelativeInput ? viewYaw : player.getYRot();
                float diff = Mth.wrapDegrees(lastTargetYaw - referenceYaw) * Mth.DEG_TO_RAD;
                float forward = Mth.cos(diff);
                float left = -Mth.sin(diff);
                if (mount != null) {
                    // Compensate for AbstractHorse strafe (0.5x) and reverse (0.25x) scaling.
                    float rawForward = forward < 0.0f ? forward * 4.0f : forward;
                    float rawLeft = left * 2.0f;
                    float scale = Math.max(1.0f, Math.max(Math.abs(rawForward), Math.abs(rawLeft)));
                    forward = rawForward / scale;
                    left = rawLeft / scale;
                }
                moveScratch[0] = forward;
                moveScratch[1] = left;
            }
            lastInjectedForward = moveScratch[0];
            lastInjectedLeft = moveScratch[1];
            hasInjectedInput = true;
            return moveScratch;
        }

        private boolean canSprint(LocalPlayer player) {
            return shouldSprint && (mount != null || player == null
                    || Mth.degreesDifferenceAbs(player.getYRot(), lastTargetYaw) <= SPRINT_MAX_YAW_ERROR);
        }

        private void beginMoving(Options options) {
            isAligning = false;
            ClientCompat.setAutoJump(options, true);
        }

        private boolean madeProgress(Vec3 playerPos, Vec3 target) {
            if (mount != null) return playerPos.distanceToSqr(progressOrigin) >= 0.25;
            double currentDistance = target.subtract(playerPos).horizontalDistance();
            if (bestTargetDistance - currentDistance >= MIN_FORWARD_PROGRESS) {
                bestTargetDistance = currentDistance;
                return true;
            }
            return false;
        }

        private boolean isRecovering(LocalPlayer player) {
            return mount == null && (jumpCooldown > 0 || stalledTicks >= RECOVERY_TICKS
                    || (stalledTicks >= COLLISION_RECOVERY_TICKS && player.horizontalCollision));
        }

        private boolean takeRecoveryJump(LocalPlayer player) {
            if (jumpCooldown > 0 || !isRecovering(player) || player.isPassenger()) return false;
            //? if <1.20.1 {
            /*if (!player.isOnGround()) return false;
            *///?} else {
            if (!player.onGround()) return false;
            //?}
            jumpCooldown = JUMP_RETRY_TICKS;
            return true;
        }

        void render() {
            Minecraft mc = Minecraft.getInstance();
            LocalPlayer player = mc.player;
            if (player == null) return;

            long now = System.nanoTime();
            lastRenderTimeNano = now;
            if (mc.isPaused()) {
                lastRotationTimeNano = now;
                return;
            }
            syncView(mc, player);
            stepRotation(player, now);
        }

        private void syncView(Minecraft mc, LocalPlayer player) {
            Camera camera = ClientCompat.mainCamera(mc);
            if (camera != null && !mc.options.getCameraType().isMirrored()) {
                viewYaw = cameraYRot(camera);
                viewPitch = cameraXRot(camera);
            } else {
                viewYaw = player.getYRot();
                viewPitch = player.getXRot();
            }
        }

        private void stepRotation(LocalPlayer player, long now) {
            float deltaTime = Mth.clamp((now - lastRotationTimeNano) / 1_000_000_000f, 0f, 0.1f);
            lastRotationTimeNano = now;

            float yawRate = tightTurn ? 12.0f : 6.5f;
            float lerpFactor = 1.0f - (float) Math.exp(-yawRate * deltaTime);
            float pitchFactor = 1.0f - (float) Math.exp(-2.5f * deltaTime);

            float yawDelta;
            float pitchDelta;
            if (WalkingMount.usesTurnInputs(mount)) {
                // Boats natively rotate their passenger with the hull.
                guideYaw = mount.getYRot();
                float lookOffset = Mth.wrapDegrees(viewYaw - guideYaw);
                yawDelta = Mth.clamp(lookOffset, -MAX_FREELOOK_YAW, MAX_FREELOOK_YAW) - lookOffset;
                pitchDelta = Mth.wrapDegrees(lastTargetPitch - guidePitch) * pitchFactor;
                guidePitch = Mth.clamp(guidePitch + pitchDelta, -90.0f, 90.0f);
            } else if (WalkingMount.requiresLookSteering(mount)) {
                yawDelta = Mth.wrapDegrees(lastTargetYaw - viewYaw) * lerpFactor;
                pitchDelta = Mth.wrapDegrees(lastTargetPitch - viewPitch) * pitchFactor;
                guideYaw = viewYaw + yawDelta;
                guidePitch = Mth.clamp(viewPitch + pitchDelta, -90.0f, 90.0f);
            } else {
                // Carry path turns into freelook without letting the camera face backwards.
                yawDelta = Mth.wrapDegrees(lastTargetYaw - guideYaw) * lerpFactor;
                pitchDelta = Mth.wrapDegrees(lastTargetPitch - guidePitch) * pitchFactor;
                guideYaw += yawDelta;
                guidePitch = Mth.clamp(guidePitch + pitchDelta, -90.0f, 90.0f);
                float lookOffset = Mth.wrapDegrees((viewYaw + yawDelta) - guideYaw);
                yawDelta += Mth.clamp(lookOffset, -MAX_FREELOOK_YAW, MAX_FREELOOK_YAW) - lookOffset;
            }

            if (Math.abs(yawDelta) > 1e-4f || Math.abs(pitchDelta) > 1e-4f) {
                player.turn(yawDelta / 0.15, pitchDelta / 0.15);
            }
            viewYaw += yawDelta;
            viewPitch = Mth.clamp(viewPitch + pitchDelta, -90.0f, 90.0f);
        }

        private void updateStatus(LocalPlayer player, double remainingBlocks) {
            String distanceText = formatDistance(remainingBlocks);
            if (!distanceText.equals(lastDistanceText) || --statusRefreshTicks <= 0) {
                lastDistanceText = distanceText;
                statusRefreshTicks = 20;
                Component status = destination.isEmpty()
                        ? Component.translatable("message.nexus.traveling_distance", distanceText)
                        : Component.translatable("message.nexus.traveling", destination, distanceText);
                EntityCompat.displayClientMessage(player, status, true);
            }
        }

        private static String formatDistance(double blocks) {
            if (blocks >= 1000.0) {
                return String.format(Locale.ROOT, "%.1f km", blocks / 1000.0);
            }
            return Math.max(1L, Math.round(blocks)) + " m";
        }

        private void finish(LocalPlayer player, Component message) {
            stopWalking();
            if (message == null) return;
            Consumer<Component> feedback = owner == null ? null : FEEDBACK.get(owner);
            if (feedback != null) feedback.accept(message);
            else EntityCompat.displayClientMessage(player, message, true);
        }

        private Vec3 pathPoint(int index) {
            BlockPos pos = activePath.get(index);
            return new Vec3(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        }

        private boolean shouldAdvance(Vec3 playerPos, Vec3 previous, Vec3 target, double horizDistSq) {
            if (isPastWaypoint(playerPos, previous, target, horizDistSq)) return true;
            // Aim at uphill steps until the player reaches them, then avoid turning back.
            return horizDistSq < 2.25 && (mount != null || target.y - playerPos.y <= 0.75);
        }

        private boolean isPastWaypoint(Vec3 playerPos, Vec3 previous, Vec3 target, double horizDistSq) {
            double ox = playerPos.x - target.x;
            double oz = playerPos.z - target.z;
            if (currentIndex == 0) {
                if (activePath.size() <= 1) return horizDistSq < 0.64;
                Vec3 next = pathPoint(1);
                double outX = next.x - target.x;
                double outZ = next.z - target.z;
                if (outX * outX + outZ * outZ < 1e-6) return horizDistSq < 0.64;
                return ox * outX + oz * outZ > 0.0;
            }

            double inX = target.x - previous.x;
            double inZ = target.z - previous.z;
            double inLenSq = inX * inX + inZ * inZ;
            if (inLenSq < 1e-6) return horizDistSq < 0.64;
            if (ox * inX + oz * inZ > 0.0) return true;
            if (horizDistSq < CORNER_BISECTOR_RADIUS_SQ && currentIndex + 1 < activePath.size()) {
                Vec3 next = pathPoint(currentIndex + 1);
                double outX = next.x - target.x;
                double outZ = next.z - target.z;
                double outLenSq = outX * outX + outZ * outZ;
                if (outLenSq >= 1e-6) {
                    double inLen = Math.sqrt(inLenSq);
                    double outLen = Math.sqrt(outLenSq);
                    double bx = inX / inLen + outX / outLen;
                    double bz = inZ / inLen + outZ / outLen;
                    if (bx * bx + bz * bz > HAIRPIN_BISECTOR_LEN_SQ && ox * bx + oz * bz > 0.0) {
                        return true;
                    }
                }
            }
            return false;
        }

        private void aimYaw(Vec3 playerPos, Vec3 target) {
            double dx = target.x - playerPos.x;
            double dz = target.z - playerPos.z;
            if (dx * dx + dz * dz >= 1e-6) lastTargetYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        }

        private float pathPitch(Vec3 playerPos) {
            if (activePath.size() < 2) return 0;

            int segmentIndex = Math.max(0, currentIndex - 1);
            Vec3 start = pathPoint(segmentIndex);
            Vec3 segment = pathPoint(segmentIndex + 1).subtract(start);
            double length = segment.horizontalDistance();
            double progress = 0;
            if (length > 0) {
                double projected = ((playerPos.x - start.x) * segment.x + (playerPos.z - start.z) * segment.z) / length;
                progress = Mth.clamp(projected, -2.25, length);
            }

            double sampleStart = progress - PITCH_SAMPLE_RADIUS;
            double sampleEnd = progress + PITCH_SAMPLE_RADIUS;
            double segmentStart = 0;
            while (segmentIndex > 0 && segmentStart > sampleStart) {
                Vec3 previous = pathPoint(--segmentIndex);
                segmentStart -= start.subtract(previous).horizontalDistance();
                start = previous;
            }

            double rise = 0;
            double run = 0;
            while (segmentIndex + 1 < activePath.size() && segmentStart < sampleEnd) {
                Vec3 end = pathPoint(++segmentIndex);
                segment = end.subtract(start);
                length = segment.horizontalDistance();
                double segmentEnd = segmentStart + length;
                if (length > 0) {
                    double overlap = Math.max(0.0, Math.min(sampleEnd, segmentEnd) - Math.max(sampleStart, segmentStart));
                    rise += segment.y * (overlap / length);
                    run += overlap;
                }
                start = end;
                segmentStart = segmentEnd;
            }
            float grade = (float) -Math.toDegrees(Math.atan2(rise, run));
            return Math.abs(grade) <= 3.0f ? 0.0f : Mth.clamp(grade * 0.6f, -20.0f, 20.0f);
        }

    }

    private static float cameraYRot(Camera camera) {
        //? if >=26.1 {
        /*return camera.yRot();
        *///?} else {
        return camera.getYRot();
        //?}
    }

    private static float cameraXRot(Camera camera) {
        //? if >=26.1 {
        /*return camera.xRot();
        *///?} else {
        return camera.getXRot();
        //?}
    }

    private static double getDistanceToSegment(Vec3 p, Vec3 a, Vec3 b) {
        Vec3 ab = b.subtract(a);
        double lengthSq = ab.lengthSqr();
        if (lengthSq == 0) return p.distanceTo(a);
        double t = Mth.clamp(p.subtract(a).dot(ab) / lengthSq, 0.0, 1.0);
        return p.distanceTo(a.add(ab.scale(t)));
    }
}
