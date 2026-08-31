package com.verr1.simlib.forge.hud;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import com.verr1.simlib.core.SimlibCore;
import com.verr1.simlib.core.hud.FakeClutterRasterizer;
import com.verr1.simlib.core.hud.HudBoxCommand;
import com.verr1.simlib.core.hud.HudCommandDispatcher;
import com.verr1.simlib.core.hud.HudCommandSink;
import com.verr1.simlib.core.hud.HudFrame;
import com.verr1.simlib.core.hud.HudFrameBuilder;
import com.verr1.simlib.core.hud.HudFrameBuffer;
import com.verr1.simlib.core.hud.HudFrameFactory;
import com.verr1.simlib.core.hud.HudFrameProvider;
import com.verr1.simlib.core.hud.HudImageCommand;
import com.verr1.simlib.core.hud.HudImageData;
import com.verr1.simlib.core.hud.HudLayer;
import com.verr1.simlib.core.hud.HudLineCommand;
import com.verr1.simlib.core.hud.HudFramePacket;
import com.verr1.simlib.core.hud.HudRectCommand;
import com.verr1.simlib.core.hud.HudRenderCommand;
import com.verr1.simlib.core.hud.HudTextCommand;
import com.verr1.simlib.core.hud.WorldBoxProjector;
import com.verr1.simlib.core.infrared.IrSeekerFrameQuery;
import com.verr1.simlib.core.infrared.IrSeekerFrameResult;
import com.verr1.simlib.core.math.Vec3d;
import com.verr1.simlib.core.radar.GameplayRadarProfile;
import com.verr1.simlib.core.radar.RadarPlatformState;
import com.verr1.simlib.core.radar.RadarRwrWarning;
import com.verr1.simlib.core.radar.RadarWeaponStatus;
import com.verr1.simlib.core.radar.SearchRadarFrame;
import com.verr1.simlib.core.radar.SearchRadarRequest;
import com.verr1.simlib.forge.SimlibWorldIds;
import com.verr1.simlib.forge.network.SensorFrameNetwork;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Forge 1.20.1 HUD adapter.
 *
 * <p>Server side: every tick a round-robin subset of online players gets its own search-radar /
 * IR / RWR sensor frame captured and shipped as a computed {@link HudFrame} over
 * {@link SensorFrameNetwork}. Client side: received frames are interpolated and drawn; the
 * delivery ack also reports the viewport so the server can lay the HUD out for that player.</p>
 */
public final class SimlibHudRenderer implements HudCommandSink {
    public static final SimlibHudRenderer INSTANCE = new SimlibHudRenderer();

    /**
     * 临时总开关（2026-08-13 应要求关闭）：false 时服务端不再采集/下发 HUD 帧，客户端也不绘制，
     * 整条 HUD 显示链路静默。调试覆盖层整理完成前保持 false；恢复时改回 true 即可。
     */
    public static volatile boolean hudEnabled = false;

    private static final int MAX_PLAYERS_PER_TICK = 4;
    private static final long IR_CAPTURE_INTERVAL_NANOS = 100_000_000L;
    private static final int MAX_BOXES = 128;
    private static final double IR_HALF_ANGLE_RADIANS = Math.toRadians(35.0);
    private static final double IR_MAX_RANGE_METERS = 2_400.0;
    private static final int DEFAULT_VIEWPORT_WIDTH = 960;
    private static final int DEFAULT_VIEWPORT_HEIGHT = 540;

    private final Map<UUID, PlayerSensorState> players = new ConcurrentHashMap<>();
    private final HudFrameBuffer buffer = new HudFrameBuffer();
    private final Map<String, TextureRef> textures = new HashMap<>();
    private final Map<String, HudImageData> imagesByKey = new HashMap<>();
    private GuiGraphics guiGraphics;
    private long lastAckedFrameVersion = Long.MIN_VALUE;
    private int nextPlayerIndex;

    private SimlibHudRenderer() {
        MinecraftForge.EVENT_BUS.register(this);
    }

    // ---- server side ----

    public void tick(MinecraftServer server) {
        if (!hudEnabled) {
            return;
        }
        List<ServerPlayer> online = new ArrayList<>(server.getPlayerList().getPlayers());
        if (online.isEmpty()) {
            return;
        }
        int count = Math.min(MAX_PLAYERS_PER_TICK, online.size());
        for (int step = 0; step < count; step++) {
            ServerPlayer player = online.get(nextPlayerIndex % online.size());
            nextPlayerIndex++;
            tickPlayer(server, player);
        }
    }

    private void tickPlayer(MinecraftServer server, ServerPlayer player) {
        UUID uuid = player.getUUID();
        String worldId = SimlibWorldIds.of(player.serverLevel());
        PlayerSensorState state = players.get(uuid);
        if (state == null || !state.worldId().equals(worldId)) {
            state = new PlayerSensorState(worldId, uuid);
            players.put(uuid, state);
        }
        long now = System.nanoTime();
        Vec3 position = new Vec3(player.getX(), player.getEyeY(), player.getZ());
        Vec3 look = player.getLookAngle();
        Vec3 velocity = player.getDeltaMovement();
        String sourceEntityId = "mc:" + uuid;
        Vec3d origin = toVec3d(position);
        Vec3d forward = toVec3d(look);
        Vec3d up = new Vec3d(0.0, 1.0, 0.0);
        RadarPlatformState platform = new RadarPlatformState(
                state.radarId(),
                sourceEntityId,
                origin,
                forward,
                up,
                toVec3d(velocity),
                now,
                server.getTickCount()
        );
        SearchRadarFrame radar = SimlibCore.lodServer().updateSearchRadar(
                worldId,
                new SearchRadarRequest(platform, GameplayRadarProfile.navalSearch())
        );
        if (now - state.lastIrCaptureNanos() >= IR_CAPTURE_INTERVAL_NANOS) {
            state.setLastIrCaptureNanos(now);
            state.setLastInfrared(SimlibCore.lodServer().queryIrSeekerFrame(
                    worldId,
                    new IrSeekerFrameQuery(
                            state.irSeekerId(),
                            origin,
                            forward,
                            up,
                            IR_HALF_ANGLE_RADIANS,
                            IR_MAX_RANGE_METERS,
                            96,
                            64,
                            24,
                            24,
                            384,
                            sourceEntityId,
                            0.5
                    )
            ));
        }
        // The player's own search radar is excluded so the HUD never warns about its own beam.
        List<RadarRwrWarning> warnings = SimlibCore.lodServer().updateRadarWarnings(
                worldId,
                state.rwrId(),
                origin,
                forward,
                up,
                Set.of(state.radarId()),
                now
        );
        List<RadarWeaponStatus> weapons = SimlibCore.lodServer().radarWeaponStatuses(worldId);
        state.provider().capture(
                radar,
                state.lastInfrared(),
                captureBoxes(player.serverLevel()),
                warnings,
                weapons,
                now
        );
        sendFrame(player, state);
    }

    private void sendFrame(ServerPlayer player, PlayerSensorState state) {
        Vec3 position = player.getEyePosition();
        Vec3 look = player.getLookAngle();
        WorldBoxProjector.CameraView view = new WorldBoxProjector.CameraView(
                new Vec3d(position.x, position.y, position.z),
                new Vec3d(look.x(), look.y(), look.z()),
                new Vec3d(0.0, 1.0, 0.0),
                Math.toRadians(70.0),
                state.viewportWidth(),
                state.viewportHeight()
        );
        HudFrameFactory.HudLayout hudLayout = layout(state.viewportWidth(), state.viewportHeight());
        HudFrame frame = state.provider().frame(view, hudLayout, 1.0);
        SensorFrameNetwork.sendToPlayer(player, HudFramePacket.encode(frame, state.imageHashes()));
    }

    public void onPlayerLoggedOut(ServerPlayer player) {
        PlayerSensorState state = players.remove(player.getUUID());
        if (state != null) {
            SimlibCore.lodServer().clearGameplayRadar(state.worldId(), state.radarId());
            SimlibCore.lodServer().clearSeekerState(state.worldId(), state.irSeekerId());
        }
    }

    public void handleAck(
            UUID playerId,
            String worldId,
            String radarId,
            String irSeekerId,
            long captureNanos,
            long deliveredNanos,
            int guiWidth,
            int guiHeight
    ) {
        if (worldId != null) {
            if (radarId != null) {
                SimlibCore.lodServer().recordRadarOutputDelivery(
                        worldId, radarId, captureNanos, deliveredNanos
                );
            }
            if (irSeekerId != null) {
                SimlibCore.lodServer().recordIrOutputDelivery(
                        worldId, irSeekerId, captureNanos, deliveredNanos
                );
            }
        }
        PlayerSensorState state = players.get(playerId);
        if (state != null) {
            state.setViewport(guiWidth, guiHeight);
        }
    }

    // ---- client side ----

    public void handleFrame(byte[] data) {
        buffer.push(HudFramePacket.decode(data));
    }

    @SubscribeEvent
    public void onRenderGui(RenderGuiEvent.Post event) {
        if (!hudEnabled) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 position = camera.getPosition();
        Vector3f look = camera.getLookVector();
        Vector3f up = camera.getUpVector();
        Window window = event.getWindow();
        int width = window.getGuiScaledWidth();
        int height = window.getGuiScaledHeight();
        WorldBoxProjector.CameraView view = new WorldBoxProjector.CameraView(
                new Vec3d(position.x, position.y, position.z),
                new Vec3d(look.x(), look.y(), look.z()),
                new Vec3d(up.x(), up.y(), up.z()),
                Math.toRadians(70.0),
                width,
                height
        );
        HudFrameFactory.HudLayout hudLayout = layout(width, height);
        HudFrame raw = buffer.frame(event.getPartialTick());
        if (raw == null) {
            return;
        }
        HudFrame frame = withFakeClutter(
                raw,
                hudLayout,
                position.x,
                position.y,
                position.z,
                Math.atan2(look.x(), look.z())
        );
        guiGraphics = event.getGuiGraphics();
        imagesByKey.clear();
        for (HudImageData image : buffer.cachedImages()) {
            imagesByKey.put(image.key(), image);
        }
        HudCommandDispatcher.render(frame, this);
        sendAckIfNew(raw, width, height);
    }

    private void sendAckIfNew(HudFrame frame, int width, int height) {
        if (frame.version() == lastAckedFrameVersion) {
            return;
        }
        lastAckedFrameVersion = frame.version();
        SensorFrameNetwork.sendAck(
                frame.worldId(),
                frame.radarId(),
                frame.irSeekerId(),
                frame.captureNanos(),
                System.nanoTime(),
                width,
                height
        );
    }

    @Override
    public void render(HudRenderCommand command) {
        if (command instanceof HudImageCommand image) {
            drawImage(image);
        } else if (command instanceof HudRectCommand rect) {
            int color = rect.colorArgb();
            guiGraphics.fill(
                    (int) rect.x(),
                    (int) rect.y(),
                    (int) (rect.x() + rect.width()),
                    (int) (rect.y() + rect.height()),
                    color
            );
        } else if (command instanceof HudBoxCommand box) {
            drawBox(box);
        } else if (command instanceof HudLineCommand line) {
            drawLine(line);
        } else if (command instanceof HudTextCommand text) {
            guiGraphics.drawString(
                    Minecraft.getInstance().font,
                    text.text(),
                    (int) text.x(),
                    (int) text.y(),
                    text.colorArgb()
            );
        }
    }

    private void drawBox(HudBoxCommand box) {
        int x0 = (int) box.x();
        int y0 = (int) box.y();
        int x1 = (int) (box.x() + box.width());
        int y1 = (int) (box.y() + box.height());
        int color = box.colorArgb();
        int thickness = Math.max(1, Math.min(3, (int) Math.ceil(
                Math.max(box.width(), box.height()) / 120.0
        )));
        guiGraphics.fill(x0, y0, x1, y0 + thickness, color);
        guiGraphics.fill(x0, y1 - thickness, x1, y1, color);
        guiGraphics.fill(x0, y0, x0 + thickness, y1, color);
        guiGraphics.fill(x1 - thickness, y0, x1, y1, color);
        if (!box.label().isBlank()) {
            guiGraphics.drawString(
                    Minecraft.getInstance().font,
                    box.label(),
                    (int) (box.x() + box.labelOffsetX()),
                    (int) (box.y() + box.labelOffsetY()),
                    color
            );
        }
    }

    private void drawLine(HudLineCommand line) {
        int color = line.colorArgb();
        int thickness = Math.max(1, (int) Math.ceil(line.lineWidth()));
        if (Math.abs(line.x2() - line.x1()) >= Math.abs(line.y2() - line.y1())) {
            int y = (int) line.y1();
            guiGraphics.fill(
                    (int) Math.min(line.x1(), line.x2()),
                    y - thickness / 2,
                    (int) Math.max(line.x1(), line.x2()),
                    y + thickness / 2 + 1,
                    color
            );
        } else {
            int x = (int) line.x1();
            guiGraphics.fill(
                    x - thickness / 2,
                    (int) Math.min(line.y1(), line.y2()),
                    x + thickness / 2 + 1,
                    (int) Math.max(line.y1(), line.y2()),
                    color
            );
        }
    }

    private void drawImage(HudImageCommand image) {
        HudImageData data = imagesByKey.get(image.imageKey());
        if (data == null) {
            return;
        }
        TextureRef ref = textures.computeIfAbsent(data.key(), key -> new TextureRef());
        ref.ensureUploaded(Minecraft.getInstance(), data);
        guiGraphics.blit(
                ref.location,
                (int) image.x(),
                (int) image.y(),
                0.0f,
                0.0f,
                (int) image.width(),
                (int) image.height(),
                data.width(),
                data.height()
        );
    }

    private HudFrame withFakeClutter(
            HudFrame frame,
            HudFrameFactory.HudLayout hudLayout,
            double originX,
            double originY,
            double originZ,
            double forwardAzimuthRadians
    ) {
        boolean hasRadarImage = frame.images().stream()
                .anyMatch(image -> image.key().startsWith("radar-"));
        if (!hasRadarImage) {
            return frame;
        }
        HudImageData clutter = FakeClutterRasterizer.rasterize(
                SimlibCore.clientHeightmap(),
                frame.worldId() == null ? "main" : frame.worldId(),
                originX,
                originY,
                originZ,
                forwardAzimuthRadians,
                Math.toRadians(45.0),
                4_800.0,
                96,
                64
        );
        HudFrameFactory.HudRect radar = hudLayout.radar();
        return HudFrameBuilder.copyOf(frame)
                .withImage(clutter)
                .add(new HudImageCommand(
                        "fake-clutter",
                        HudLayer.BACKGROUND,
                        radar.x(),
                        radar.y(),
                        radar.width(),
                        radar.height(),
                        clutter.key(),
                        1.0
                ))
                .build();
    }

    private static List<WorldBoxProjector.WorldBox> captureBoxes(ServerLevel level) {
        List<WorldBoxProjector.WorldBox> boxes = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (boxes.size() >= MAX_BOXES) {
                return boxes;
            }
            if (entity.isRemoved() || entity instanceof ServerPlayer) {
                continue;
            }
            AABB bounds = entity.getBoundingBox();
            boxes.add(new WorldBoxProjector.WorldBox(
                    new Vec3d(
                            (bounds.minX + bounds.maxX) * 0.5,
                            (bounds.minY + bounds.maxY) * 0.5,
                            (bounds.minZ + bounds.maxZ) * 0.5
                    ),
                    new Vec3d(
                            (bounds.maxX - bounds.minX) * 0.5,
                            (bounds.maxY - bounds.minY) * 0.5,
                            (bounds.maxZ - bounds.minZ) * 0.5
                    ),
                    entity.getType().toString(),
                    0xffff6060
            ));
        }
        return boxes;
    }

    private static Vec3d toVec3d(Vec3 value) {
        return new Vec3d(value.x, value.y, value.z);
    }

    private static HudFrameFactory.HudLayout layout(int width, int height) {
        double radarWidth = Math.max(180.0, width * 0.22);
        double topHeight = Math.max(120.0, height * 0.32);
        double panelHeight = Math.max(80.0, height * 0.18);
        double panelWidth = Math.max(180.0, width * 0.22);
        return new HudFrameFactory.HudLayout(
                new HudFrameFactory.HudRect(8.0, 8.0, radarWidth, topHeight),
                new HudFrameFactory.HudRect(8.0 + radarWidth + 8.0, 8.0, radarWidth, topHeight),
                new HudFrameFactory.HudRect(8.0, 8.0 + topHeight + 8.0, radarWidth, panelHeight),
                new HudFrameFactory.HudRect(
                        8.0 + radarWidth + 8.0,
                        8.0 + topHeight + 8.0,
                        radarWidth,
                        panelHeight
                ),
                new HudFrameFactory.HudRect(
                        width - panelWidth - 8.0,
                        8.0,
                        panelWidth,
                        height * 0.22
                )
        );
    }

    private static String sanitize(String value) {
        return value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_");
    }

    private static final class PlayerSensorState {
        private final String worldId;
        private final String radarId;
        private final String irSeekerId;
        private final String rwrId;
        private final HudFrameProvider provider;
        private final Map<String, Integer> imageHashes = new HashMap<>();
        private long lastIrCaptureNanos;
        private IrSeekerFrameResult lastInfrared;
        private int viewportWidth = DEFAULT_VIEWPORT_WIDTH;
        private int viewportHeight = DEFAULT_VIEWPORT_HEIGHT;

        PlayerSensorState(String worldId, UUID playerId) {
            this.worldId = worldId;
            this.radarId = "hud-search:" + playerId;
            this.irSeekerId = "hud-ir:" + playerId;
            this.rwrId = "hud-rwr:" + playerId;
            this.provider = new HudFrameProvider(worldId);
        }

        String worldId() {
            return worldId;
        }

        String radarId() {
            return radarId;
        }

        String irSeekerId() {
            return irSeekerId;
        }

        String rwrId() {
            return rwrId;
        }

        HudFrameProvider provider() {
            return provider;
        }

        Map<String, Integer> imageHashes() {
            return imageHashes;
        }

        long lastIrCaptureNanos() {
            return lastIrCaptureNanos;
        }

        void setLastIrCaptureNanos(long value) {
            this.lastIrCaptureNanos = value;
        }

        IrSeekerFrameResult lastInfrared() {
            return lastInfrared;
        }

        void setLastInfrared(IrSeekerFrameResult value) {
            this.lastInfrared = value;
        }

        int viewportWidth() {
            return viewportWidth;
        }

        int viewportHeight() {
            return viewportHeight;
        }

        void setViewport(int width, int height) {
            if (width > 0) {
                this.viewportWidth = width;
            }
            if (height > 0) {
                this.viewportHeight = height;
            }
        }
    }

    private static final class TextureRef {
        private ResourceLocation location;
        private DynamicTexture texture;
        private int width;
        private int height;
        private int contentHash;

        void ensureUploaded(Minecraft minecraft, HudImageData data) {
            byte[] rgba = data.rgba();
            int nextHash = Arrays.hashCode(rgba);
            if (texture != null
                    && nextHash == contentHash
                    && width == data.width()
                    && height == data.height()) {
                return;
            }
            if (texture != null && (width != data.width() || height != data.height())) {
                texture.close();
                texture = null;
                location = null;
            }
            if (texture == null) {
                NativeImage created = new NativeImage(data.width(), data.height(), false);
                fill(created, data.width(), data.height(), rgba);
                texture = new DynamicTexture(created);
                location = new ResourceLocation("simlib", "hud/" + sanitize(data.key()));
                minecraft.getTextureManager().register(location, texture);
            } else {
                fill(texture.getPixels(), data.width(), data.height(), rgba);
            }
            texture.upload();
            width = data.width();
            height = data.height();
            contentHash = nextHash;
        }

        private static void fill(NativeImage image, int width, int height, byte[] rgba) {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int offset = (y * width + x) * 4;
                    int r = rgba[offset] & 0xff;
                    int g = rgba[offset + 1] & 0xff;
                    int b = rgba[offset + 2] & 0xff;
                    int a = rgba[offset + 3] & 0xff;
                    image.setPixelRGBA(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                }
            }
        }
    }
}
