package com.earthloop;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.math.Axis;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Scroll to zoom, drag to pan. Opens on you and follows you until you drag. */
public class MapScreen extends Screen {
    private static int zoom = 2; // 2^zoom blocks per screen unit, remembered between openings

    private int left, top, mapWidth, mapHeight;
    private double centerX, centerZ;
    private boolean follow = true;

    public MapScreen() {
        super(Component.literal("World Map"));
    }

    @Override
    protected void init() {
        left = 8;
        top = 22;
        mapWidth = width - 16;
        mapHeight = height - 62;

        addRenderableWidget(Button.builder(label("Map", ClientMap.enabled), b -> {
            ClientMap.enabled = !ClientMap.enabled;
            ClientMap.saveSettings();
            b.setMessage(label("Map", ClientMap.enabled));
        }).bounds(left, height - 24, 70, 20).build());
        addRenderableWidget(Button.builder(label("Fog", ClientMap.fog), b -> {
            ClientMap.fog = !ClientMap.fog;
            ClientMap.saveSettings();
            b.setMessage(label("Fog", ClientMap.fog));
        }).bounds(left + 74, height - 24, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Find me"), b -> findMe())
                .bounds(left + 148, height - 24, 70, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Whole world"), b -> wholeWorld())
                .bounds(left + 222, height - 24, 80, 20).build());
    }

    private static Component label(String name, boolean on) {
        return Component.literal(name + ": " + (on ? "ON" : "OFF"));
    }

    private void findMe() {
        follow = true;
        zoom = Math.min(zoom, 2);
    }

    private int maxZoom(Geography geo) {
        int z = 0;
        while ((long) mapWidth << z < geo.width && (long) mapHeight << z < geo.depth) z++;
        return z;
    }

    private void wholeWorld() {
        if (ClientMap.geography == null) return;
        follow = false;
        centerX = 0;
        centerZ = 0;
        zoom = maxZoom(ClientMap.geography);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g);
        g.fill(left - 1, top - 1, left + mapWidth + 1, top + mapHeight + 1, 0xFF888888);
        g.fill(left, top, left + mapWidth, top + mapHeight, 0xFF000000);

        Geography geo = ClientMap.geography;
        if (geo == null) {
            g.drawCenteredString(font, "Only available in the Earth Loop overworld", width / 2, height / 2, 0xFFFFFF);
        } else if (!ClientMap.enabled) {
            g.drawCenteredString(font, "The map is off. Turn it on below.", width / 2, height / 2, 0xFFFFFF);
        } else {
            drawMap(g, geo, mouseX, mouseY, partialTick);
        }
        super.render(g, mouseX, mouseY, partialTick);
    }

    private void drawMap(GuiGraphics g, Geography geo, int mouseX, int mouseY, float partialTick) {
        zoom = Math.max(0, Math.min(maxZoom(geo), zoom));
        double playerX = minecraft.player.getX(), playerZ = minecraft.player.getZ();
        if (follow) {
            centerX = playerX;
            centerZ = playerZ;
        }
        double scale = 1 << zoom;
        int level = Math.max(0, zoom - 1);
        double span = MapTiles.SIZE * (double) (1 << level);
        double originX = centerX - mapWidth / 2.0 * scale, originZ = centerZ - mapHeight / 2.0 * scale;
        int firstX = (int) Math.floor(originX / span), lastX = (int) Math.floor((originX + mapWidth * scale) / span);
        int firstZ = (int) Math.floor(originZ / span), lastZ = (int) Math.floor((originZ + mapHeight * scale) / span);

        MapTiles.update();
        g.enableScissor(left, top, left + mapWidth, top + mapHeight);
        MapTiles.Key wanted = null;
        double best = Double.MAX_VALUE;
        for (int tx = firstX; tx <= lastX; tx++) {
            for (int tz = firstZ; tz <= lastZ; tz++) {
                MapTiles.Key key = new MapTiles.Key(level, tx, tz);
                MapTiles.Tile tile = MapTiles.get(geo, key);
                float x = (float) (left + (tx * span - originX) / scale);
                float y = (float) (top + (tz * span - originZ) / scale);
                float size = (float) (span / scale);
                if (tile == null) {
                    double d = Math.hypot((tx + 0.5) * span - centerX, (tz + 0.5) * span - centerZ);
                    if (d < best) {
                        best = d;
                        wanted = key;
                    }
                    drawCoarser(g, geo, key, x, y, size);
                } else {
                    blit(g, tile, x, y, size, 0, 0, MapTiles.SIZE);
                }
            }
        }
        if (wanted != null) MapTiles.request(geo, wanted);
        g.disableScissor();
        if (MapTiles.busy()) g.drawString(font, "Drawing...", left + 4, top + 4, 0xFFFF55);

        // You are here: an arrow that points the way you are facing
        double dx = playerX - centerX, dz = playerZ - centerZ;
        dx -= Math.round(dx / geo.width) * (double) geo.width;
        dz -= Math.round(dz / geo.depth) * (double) geo.depth;
        float ax = (float) (left + mapWidth / 2.0 + dx / scale);
        float az = (float) (top + mapHeight / 2.0 + dz / scale);
        if (ax >= left && ax < left + mapWidth && az >= top && az < top + mapHeight) {
            g.pose().pushPose();
            g.pose().translate(ax, az, 100);
            g.pose().mulPose(Axis.ZP.rotationDegrees(minecraft.player.getViewYRot(partialTick) + 180));
            arrow(g, 1, 0xFF000000);
            arrow(g, 0, 0xFFFF3030);
            g.pose().popPose();
        }

        Geography.Column here = geo.sample(minecraft.player.getBlockX(), minecraft.player.getBlockZ());
        g.drawString(font, String.format("You: X %d Y %d Z %d  %.1f%s  %s",
                minecraft.player.getBlockX(), minecraft.player.getBlockY(), minecraft.player.getBlockZ(),
                Math.abs(here.latitude), here.latitude >= 0 ? "N" : "S", here.region), left, 8, 0xFFFFFF);
        if (mouseX >= left && mouseX < left + mapWidth && mouseY >= top && mouseY < top + mapHeight) {
            int x = Geography.wrap((int) (originX + (mouseX - left) * scale), geo.width);
            int z = Geography.wrap((int) (originZ + (mouseY - top) * scale), geo.depth);
            boolean known = !ClientMap.fog || ClientMap.explored.contains(ClientMap.key(x >> 4, z >> 4));
            String text = "X " + x + "  Z " + z + (known ? "  " + geo.sample(x, z).region : "");
            g.drawString(font, text, left, height - 36, 0xCCCCCC);
        }
    }

    /** While a square is still being drawn, stretch a zoomed-out one over its place. */
    private void drawCoarser(GuiGraphics g, Geography geo, MapTiles.Key key, float x, float y, float size) {
        for (int up = 1; up <= 6; up++) {
            MapTiles.Key parent = new MapTiles.Key(key.level() + up, key.x() >> up, key.z() >> up);
            MapTiles.Tile tile = MapTiles.get(geo, parent);
            if (tile == null) continue;
            int part = MapTiles.SIZE >> up;
            if (part < 1) return;
            int mask = (1 << up) - 1;
            blit(g, tile, x, y, size, (key.x() & mask) * part, (key.z() & mask) * part, part);
            return;
        }
    }

    private static void blit(GuiGraphics g, MapTiles.Tile tile, float x, float y, float size,
            int u, int v, int part) {
        g.pose().pushPose();
        g.pose().translate(x, y, 0);
        g.pose().scale(size / part, size / part, 1);
        g.blit(tile.id, 0, 0, (float) u, (float) v, part, part, MapTiles.SIZE, MapTiles.SIZE);
        g.pose().popPose();
    }

    private static void arrow(GuiGraphics g, int border, int color) {
        for (int row = 0; row < 11; row++) {
            int half = row / 2;
            g.fill(-half - border, row - 6 - border, half + 1 + border, row - 5 + border, color);
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double delta) {
        Geography geo = ClientMap.geography;
        if (geo == null) return false;
        double before = 1 << zoom;
        zoom = Math.max(0, Math.min(maxZoom(geo), zoom + (delta > 0 ? -1 : 1)));
        if (!follow) { // keep the point under the mouse still
            double change = before - (1 << zoom);
            centerX += (mouseX - left - mapWidth / 2.0) * change;
            centerZ += (mouseY - top - mapHeight / 2.0) * change;
        }
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (mouseY >= top + mapHeight) return false;
        follow = false;
        centerX -= dragX * (1 << zoom);
        centerZ -= dragY * (1 << zoom);
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (ClientMap.KEY.matches(key, scanCode)) {
            onClose();
            return true;
        }
        if (key == InputConstants.KEY_SPACE) {
            findMe();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
