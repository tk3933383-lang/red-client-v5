package de.redclient;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.*;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.ActionResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Box;
import java.util.*;

public class WorldFx {
    public static final String[] NAMES = {"Rot", "Orange", "Gelb", "Weiß", "Pink", "Lila", "Hellblau", "Grün", "Blau", "Koralle"};
    static final float[][] RGB = {{1, .1f, .1f}, {1, .6f, .2f}, {1, .9f, .2f}, {1, 1, 1}, {1, .3f, .8f},
            {.7f, .4f, 1}, {.35f, .8f, 1}, {.3f, 1, .6f}, {.2f, .3f, 1}, {1, .35f, .45f}};
    static int index(String id) { return Math.floorMod(RedClient.config.get(id + ".color", 0), NAMES.length); }
    static float[] rgb(String id) { return RGB[index(id)]; }
    static int argb(String id) {
        float[] k = rgb(id);
        return 0xFF000000 | (int) (k[0] * 255) << 16 | (int) (k[1] * 255) << 8 | (int) (k[2] * 255);
    }

    private record Mark(Vec3d pos, long time) {}
    private static final Deque<Mark> trail = new ArrayDeque<>(), jumps = new ArrayDeque<>(), beams = new ArrayDeque<>();
    private static final Map<LivingEntity, Long> hit = new HashMap<>();
    private static boolean wasOnGround;

    static void register() {
        AttackEntityCallback.EVENT.register((player, world, hand, entity, result) -> {
            if (world.isClient() && entity instanceof LivingEntity l) hit.put(l, System.currentTimeMillis());
            return ActionResult.PASS;
        });
        ClientTickEvents.END_CLIENT_TICK.register(WorldFx::tick);
        WorldRenderEvents.AFTER_ENTITIES.register(WorldFx::render);
    }

    private static void tick(MinecraftClient c) {
        var p = c.player;
        if (p == null) { trail.clear(); jumps.clear(); beams.clear(); hit.clear(); return; }
        long now = System.currentTimeMillis();
        if (wasOnGround && !p.isOnGround() && p.getVelocity().y > 0) jumps.add(new Mark(p.getEntityPos(), now));
        wasOnGround = p.isOnGround();
        if (trail.isEmpty() || trail.peekLast().pos().squaredDistanceTo(p.getEntityPos()) > .04)
            trail.add(new Mark(p.getEntityPos(), now));
        trail.removeIf(m -> now - m.time() > cfgTime());
        jumps.removeIf(m -> now - m.time() > 800);
        beams.removeIf(m -> now - m.time() > 1500);
        hit.entrySet().removeIf(e -> {
            if (e.getKey().isDead()) { beams.add(new Mark(e.getKey().getEntityPos(), now)); return true; }
            return now - e.getValue() > 5000;
        });
    }

    private static long cfgTime() { return RedClient.config.get("trail.time", 2) * 1000L; }

    private static void render(WorldRenderContext ctx) {
        MinecraftClient c = MinecraftClient.getInstance();
        if (c.player == null || c.world == null || ctx.consumers() == null) return;
        Config cfg = RedClient.config;
        MatrixStack m = ctx.matrices();
        Vec3d cam = c.gameRenderer.getCamera().getCameraPos();
        VertexConsumer v = ctx.consumers().getBuffer(RenderLayers.lines());
        float delta = c.getRenderTickCounter().getTickProgress(false);
        long now = System.currentTimeMillis();
        m.push();
        m.translate(-cam.x, -cam.y, -cam.z);

        if (cfg.on("hitbox")) {
            float[] k = rgb("hitbox");
            for (var e : c.world.getEntities()) {
                if (e == c.player || !(e instanceof LivingEntity) || e.isInvisible()) continue;
                var box = e.getBoundingBox().offset(e.getLerpedPos(delta).subtract(e.getEntityPos()));
                // 12 Kanten: jede verbindet zwei Ecken, die sich in einer Achse unterscheiden
                for (int i = 0; i < 8; i++)
                    for (int bit = 1; bit < 8; bit <<= 1)
                        if ((i & bit) == 0) line(m, v, corner(box, i), corner(box, i | bit), k);
            }
        }
        if (cfg.on("trail")) {
            Vec3d last = null;
            for (Mark t : trail) {
                Vec3d pos = t.pos().add(0, .1, 0);
                if (last != null && last.squaredDistanceTo(pos) < 9) line(m, v, last, pos, rgb("trail"));
                last = pos;
            }
        }
        if (cfg.on("jump")) for (Mark j : jumps) {
            double r = .3 + (now - j.time()) / 800.0 * cfg.get("jump.size", 2) * .7;
            Vec3d last = j.pos().add(r, .05, 0);
            for (int i = 1; i <= 32; i++) {
                double a = i * Math.PI / 16;
                Vec3d next = j.pos().add(Math.cos(a) * r, .05, Math.sin(a) * r);
                line(m, v, last, next, rgb("jump"));
                last = next;
            }
        }
        if (cfg.on("kill")) for (Mark b : beams) {
            float[] k = rgb("kill");
            for (int i = 0; i < 9; i++) {
                Vec3d base = b.pos().add((i % 3 - 1) * .08, 0, (i / 3 - 1) * .08);
                line(m, v, base, base.add(0, cfg.get("kill.height", 20), 0), k);
            }
        }
        if (!c.options.getPerspective().isFirstPerson() && !c.player.isInvisible()) cosmetics(c, m, v, delta, now);
        m.pop();
    }

    // Nur auf deinem Bildschirm sichtbar
    public static final String[] BACK = {"Keine", "Engelsflügel", "Dämonenflügel", "Umhang", "Schmetterling"};
    public static final String[] HEAD = {"Keine", "China-Hut", "Zylinder", "Heiligenschein", "Hörner", "Krone"};
    public static final String[] AURA = {"Keine", "Ringe", "Kristalle", "Sterne", "Herzen"};

    private static float[] mix(double t) {
        float[] a = RGB[RedClient.config.get("cos.color", 0)], b = RGB[RedClient.config.get("cos.color2", 0)];
        float f = (float) Math.max(0, Math.min(1, t));
        return new float[]{a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f, a[2] + (b[2] - a[2]) * f};
    }

    private static Vec3d ring(Vec3d center, double r, double angle) {
        return center.add(Math.cos(angle) * r, 0, Math.sin(angle) * r);
    }

    // Dreieck aus dicht nebeneinander liegenden Linien ausfüllen
    private static void fill(MatrixStack m, VertexConsumer v, Vec3d a, Vec3d b, Vec3d c, float[] k) {
        for (int i = 0; i <= 16; i++) line(m, v, a, b.lerp(c, i / 16.0), k);
    }

    private static void cosmetics(MinecraftClient c, MatrixStack m, VertexConsumer v, float delta, long now) {
        Config cfg = RedClient.config;
        int back = cfg.get("cos.back", 0), head = cfg.get("cos.head", 0), aura = cfg.get("cos.aura", 0);
        Vec3d feet = c.player.getLerpedPos(delta);
        double h = c.player.getHeight();
        Vec3d crown = feet.add(0, h, 0);

        for (int i = 0; i < 48; i++) {
            double a = i * Math.PI / 24, b = (i + 1) * Math.PI / 24, t = i / 47.0;
            if (head == 1) {
                Vec3d p = ring(crown, .6, a);
                line(m, v, crown.add(0, .35, 0), p, mix(t));
                line(m, v, p, ring(crown, .6, b), mix(1));
            } else if (head == 2) {
                Vec3d low = ring(crown, .25, a), high = ring(crown.add(0, .5, 0), .25, a);
                line(m, v, low, high, mix(0));
                line(m, v, high, ring(crown.add(0, .5, 0), .25, b), mix(1));
                line(m, v, ring(crown, .42, a), ring(crown, .42, b), mix(.5));
            } else if (head == 3) {
                // flacher, gefüllter Ring
                Vec3d mid = crown.add(0, .42, 0);
                for (double r = .26; r <= .33; r += .012)
                    line(m, v, ring(mid, r, a), ring(mid, r, b), mix(t));
            } else if (head == 5) {
                Vec3d low = crown.add(0, .02, 0), high = crown.add(0, .14, 0);
                for (double y = 0; y <= .12; y += .02)
                    line(m, v, ring(low.add(0, y, 0), .3, a), ring(low.add(0, y, 0), .3, b), mix(y * 6));
                if (i % 8 == 0)
                    fill(m, v, ring(high, .3, a + Math.PI / 12), ring(high, .3, a), ring(high, .3, a + Math.PI / 6), mix(1));
                if (i % 8 == 4) line(m, v, ring(high, .31, a), ring(high.add(0, .04, 0), .31, a), mix(0));
            }
            if (aura == 1) {
                Vec3d mid = feet.add(0, .1 + (Math.sin(now / 400.0) + 1) * h / 2, 0);
                line(m, v, ring(mid, .7, a), ring(mid, .7, b), mix(t));
            }
        }

        double yaw = Math.toRadians(c.player.bodyYaw);
        Vec3d behind = new Vec3d(Math.sin(yaw), 0, -Math.cos(yaw)), right = new Vec3d(Math.cos(yaw), 0, Math.sin(yaw));

        if (head == 4) for (int side = -1; side <= 1; side += 2) {
            Vec3d base = crown.add(right.multiply(side * .18)), bend = base.add(right.multiply(side * .2)).add(0, .2, 0);
            line(m, v, base, bend, mix(0));
            line(m, v, bend, bend.add(0, .25, 0), mix(1));
        }

        if (back == 1 || back == 2) {
            Vec3d root = feet.add(behind.multiply(.2)).add(0, h * .7, 0);
            double flap = Math.sin(now / 300.0) * .2;
            for (int side = -1; side <= 1; side += 2) {
                Vec3d out = right.multiply(side).add(behind.multiply(.3 + flap));
                Vec3d tip = root.add(out.multiply(1.1)).add(0, .65, 0), last = tip;
                for (int f = 0; f < 6; f++) {
                    // Engel: lange Federn, Dämon: spitze Zacken
                    Vec3d end = root.add(out.multiply(1.2 - f * .18)).add(0, back == 1 ? .1 - f * .15 : -.1 - f % 2 * .45, 0);
                    fill(m, v, last, root, end, mix(f / 5.0));
                    last = end;
                }
                line(m, v, root, tip, mix(1));
            }
        } else if (back == 4) {
            Vec3d root = feet.add(behind.multiply(.2)).add(0, h * .65, 0);
            double flap = Math.sin(now / 250.0) * .25;
            for (int side = -1; side <= 1; side += 2) {
                Vec3d out = right.multiply(side).add(behind.multiply(.25 + flap));
                for (int part = 0; part < 2; part++) { // oberer und unterer Flügel
                    double cx = part == 0 ? .6 : .42, cy = part == 0 ? .28 : -.3, r = part == 0 ? .42 : .28;
                    Vec3d last = null;
                    for (int i = 0; i <= 20; i++) {
                        double a = i * Math.PI / 10;
                        Vec3d p = root.add(out.multiply(cx + Math.cos(a) * r)).add(0, cy + Math.sin(a) * r, 0);
                        if (last != null) fill(m, v, root, last, p, mix(i / 20.0));
                        last = p;
                    }
                }
            }
        } else if (back == 3) {
            Vec3d top = feet.add(behind.multiply(.18)).add(0, h * .75, 0);
            double swing = .15 + Math.min(.6, c.player.getVelocity().horizontalLength() * 2);
            for (int i = 0; i <= 8; i++) {
                Vec3d from = top.add(right.multiply(-.28 + i * .07));
                line(m, v, from, from.add(behind.multiply(swing)).add(0, -h * .6, 0), mix(i / 8.0));
            }
        }

        if (aura >= 2) for (int i = 0; i < 6; i++) {
            Vec3d p = ring(feet.add(0, h * .5 + Math.sin(now / 500.0 + i) * .4, 0), .9, now / 900.0 + i * Math.PI / 3);
            if (aura == 2) { // Kristall
                Vec3d up = p.add(0, .18, 0), down = p.add(0, -.18, 0);
                for (int k = 0; k < 4; k++) {
                    Vec3d e = ring(p, .08, k * Math.PI / 2), next = ring(p, .08, (k + 1) * Math.PI / 2);
                    line(m, v, up, e, mix(0));
                    line(m, v, down, e, mix(1));
                    line(m, v, e, next, mix(.5));
                }
            } else {
                Vec3d side = right.multiply(.16), up = new Vec3d(0, .16, 0);
                if (aura == 3) { // Stern: fünf Zacken
                    for (int k = 0; k < 5; k++) {
                        double t = k * Math.PI * 2 / 5, d = Math.PI / 5;
                        Vec3d tip = p.add(side.multiply(Math.sin(t))).add(up.multiply(Math.cos(t)));
                        Vec3d l = p.add(side.multiply(Math.sin(t - d) * .45)).add(up.multiply(Math.cos(t - d) * .45));
                        Vec3d r = p.add(side.multiply(Math.sin(t + d) * .45)).add(up.multiply(Math.cos(t + d) * .45));
                        fill(m, v, tip, l, r, mix(k / 4.0));
                        fill(m, v, p, l, r, mix(k / 4.0));
                    }
                } else { // Herz
                    Vec3d bottom = p.subtract(up), mid = p.add(up.multiply(.4));
                    for (int dir = -1; dir <= 1; dir += 2) {
                        Vec3d out = p.add(side.multiply(dir)).add(up.multiply(.4));
                        Vec3d top = p.add(side.multiply(dir * .5)).add(up);
                        fill(m, v, bottom, mid, out, mix(.3));
                        fill(m, v, top, mid, out, mix(.7));
                    }
                }
            }
        }
    }

    private static Vec3d corner(Box b, int i) {
        return new Vec3d((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY,
                (i & 4) == 0 ? b.minZ : b.maxZ);
    }

    private static void line(MatrixStack m, VertexConsumer v, Vec3d a, Vec3d b, float[] k) {
        var entry = m.peek();
        Vec3d n = b.subtract(a).normalize();
        for (Vec3d p : new Vec3d[]{a, b})
            v.vertex(entry, (float) p.x, (float) p.y, (float) p.z).color(k[0], k[1], k[2], 1f)
             .normal(entry, (float) n.x, (float) n.y, (float) n.z).lineWidth(2f);
    }
}
