package dev.chainlink.ui;

import com.mojang.blaze3d.platform.NativeImage;
import dev.chainlink.core.drive.DriveException;
import dev.chainlink.core.drive.SyncRecord;
import dev.chainlink.core.world.WorldPreview;
import dev.chainlink.shared.WorldCopies;
import dev.chainlink.sync.GoogleAccount;
import dev.chainlink.sync.WorldSync;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Google sign-in, and which of the player's own worlds are kept in their Google Drive for their other computers. */
public final class SyncScreen extends Screen {
    private static final int ROW = 46, PICTURE = 40, PAD = 8;
    private static final ResourceLocation NO_PICTURE = ResourceLocation.withDefaultNamespace("textures/misc/unknown_server.png");
    private final Screen parent;
    private final List<Hit> hits = new ArrayList<>();
    private final Map<String, WorldSync.Preview> previews = new HashMap<>();
    private final Map<String, FaviconTexture> pictures = new HashMap<>();
    private boolean closed;
    private int reloads;
    private WorldSync.Found found;
    private int scroll, ticks;
    private boolean working;

    private record Hit(int x, int y, int w, int h, Runnable action) {}

    public SyncScreen(Screen parent) {
        super(Component.translatable("chainlink.sync.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        closed = false;
        reload();
    }

    private void reload() {
        int now = ++reloads;
        WorldSync.list(f -> {
            found = f;
            WorldSync.previews(f.worlds(), () -> !closed && now == reloads, (world, preview) -> show(key(world), preview));
        });
    }

    private static String key(WorldSync.World world) {
        return world.folder() != null ? "here " + world.folder() : "drive " + world.file().id();
    }

    private void show(String key, WorldSync.Preview preview) {
        previews.put(key, preview);
        if (closed || preview.picture() == null) return;
        try {
            pictures.computeIfAbsent(key, k -> FaviconTexture.forWorld(minecraft.getTextureManager(), "chainlink-sync " + k))
                    .upload(NativeImage.read(preview.picture()));
        } catch (IOException | RuntimeException e) {
            // Not a picture Minecraft can show, so the row keeps the question mark.
        }
    }

    /** Also when the delete question opens. The pictures are read again afterwards. */
    @Override
    public void removed() {
        closed = true;
        pictures.values().forEach(FaviconTexture::close);
        pictures.clear();
    }

    @Override
    public void tick() {
        // Read again when an upload or download ends.
        boolean now = found != null && found.worlds().stream().anyMatch(w -> w.folder() != null && WorldSync.job(w.folder()) != null);
        if (working && !now) reload();
        else if (++ticks % 100 == 0 && now) reload();
        working = now;
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        hits.clear();
        Ore.background(g, width, height);
        int w = Math.min(380, width - 20), x = (width - w) / 2, y = 10, h = height - 20;
        Ore.panel(g, x, y, w, h);
        int ix = x + PAD, iw = w - PAD * 2, cy = y + PAD;
        Ore.chainIcon(g, ix, cy);
        g.drawString(font, title.copy().withStyle(ChatFormatting.UNDERLINE), ix + 24, cy + 5, Ore.WHITE, false);
        cy += 24;
        for (var line : font.split(Component.translatable("chainlink.sync.about"), iw)) {
            g.drawString(font, line, ix, cy, Ore.MUTED, false);
            cy += 10;
        }
        cy += 4;
        cy = account(g, mx, my, ix, cy, iw);

        int footer = 30;
        if (GoogleAccount.signedIn()) worlds(g, mx, my, ix, cy, iw, y + h - footer - cy);
        int fy = y + h - footer + 6;
        if (found != null && found.problem() != null) {
            g.drawString(font, Ore.fit(font, found.problem().text().getString(), iw - 90), ix, fy + 5, Ore.AMBER, false);
        }
        button(g, mx, my, ix + iw - 80, fy, 80, Component.translatable("gui.done"), Ore.Style.LIGHT, this::onClose);
    }

    private int account(GuiGraphics g, int mx, int my, int x, int y, int w) {
        boolean in = GoogleAccount.signedIn(), waiting = GoogleAccount.isWaiting();
        Component label = Component.translatable(waiting ? "gui.cancel" : in ? "chainlink.sync.sign_out" : "chainlink.sync.sign_in");
        Component text = waiting ? Component.translatable("chainlink.sync.waiting")
                : in ? Component.translatable("chainlink.sync.signed_in", GoogleAccount.address())
                // Nothing about worlds or disk space, since only the sign-in failed.
                : GoogleAccount.problem() == DriveException.Kind.OTHER ? Component.translatable("chainlink.sync.sign_in.failed")
                : GoogleAccount.problem() != null ? WorldSync.Problem.of(GoogleAccount.problem()).text()
                : Component.translatable("chainlink.sync.signed_out");
        int bw = font.width(label) + 14;
        var lines = font.split(text, w - bw - 18);
        int h = Math.max(26, lines.size() * 10 + 8);
        Ore.box(g, x, y, w, h, Ore.PICK);
        for (int i = 0; i < lines.size(); i++) g.drawString(font, lines.get(i), x + 6, y + 5 + i * 10, Ore.WHITE, false);
        button(g, mx, my, x + w - bw - 4, y + 4, bw, label, in ? Ore.Style.DARK : Ore.Style.GREEN, () -> {
            if (waiting) GoogleAccount.cancelSignIn();
            else if (in) WorldSync.signOut(this::reload);
            else GoogleAccount.signIn(this::reload);
        });
        return y + h + 6;
    }

    private void worlds(GuiGraphics g, int mx, int my, int x, int y, int w, int h) {
        Ore.box(g, x, y, w, h, Ore.ROW_LINE);
        List<WorldSync.World> all = found == null ? List.of() : found.worlds();
        int fit = Math.max(1, (h - 4) / ROW);
        scroll = Math.max(0, Math.min(scroll, Math.max(0, all.size() - fit)));
        if (all.isEmpty()) {
            g.drawString(font, Component.translatable(found == null ? "chainlink.copies.loading" : "chainlink.sync.none"),
                    x + 6, y + 8, Ore.MUTED, false);
        }
        int ry = y + 2;
        for (int i = scroll; i < Math.min(all.size(), scroll + fit); i++, ry += ROW) row(g, mx, my, all.get(i), x, ry, w);
    }

    private void row(GuiGraphics g, int mx, int my, WorldSync.World world, int x, int y, int w) {
        WorldSync.Job job = world.folder() == null ? null : WorldSync.job(world.folder());
        String state;
        int bx = x + w - 4;
        if (world.folder() == null) {
            state = world.stopped() ? "stopped" : "drive";
            bx = right(g, mx, my, bx, y, "download", Ore.Style.GREEN, () -> {
                WorldSync.add(world);
                reload();
            });
            bx = right(g, mx, my, bx, y, "delete", Ore.Style.DARK, () -> confirmTrash(world));
        } else if (world.record() == null) {
            state = "off";
            bx = right(g, mx, my, bx, y, "on", Ore.Style.LIGHT, () -> {
                WorldSync.turnOn(world.folder());
                reload();
            });
        } else {
            state = job != null ? job.upload ? "up" : "down" : WorldSync.isOpen(world.folder()) ? "playing"
                    : world.record().changed() ? "changed" : "synced";
            bx = right(g, mx, my, bx, y, "stop", Ore.Style.DARK, () -> confirmStop(world));
        }
        FaviconTexture picture = pictures.get(key(world));
        g.blit(picture == null ? NO_PICTURE : picture.textureLocation(), x + 4, y + 3, PICTURE, PICTURE, 0, 0, 64, 64, 64, 64);

        WorldSync.Preview preview = previews.get(key(world));
        WorldPreview about = preview == null ? WorldPreview.NONE : preview.about();
        Component stateText = Component.translatable("chainlink.sync.state." + state, job == null ? 0 : job.percent());
        List<String> facts = new ArrayList<>();
        if (about.played() > 0) facts.add(played(about).getString());
        if (!about.mode().isEmpty()) facts.add(mode(about).getString());
        long uploaded = world.file() == null ? 0 : WorldSync.uploadedAt(world.file());
        Component when = uploaded > 0 ? Component.translatable("chainlink.sync.uploaded", when(uploaded))
                : about.lastPlayed() > 0 ? Component.translatable("chainlink.sync.last_played", when(about.lastPlayed())) : Component.empty();
        int tx = x + PICTURE + 10, tw = bx - tx - 4, ty = y + 4;
        g.drawString(font, Ore.fit(font, world.name(), tw), tx, ty, Ore.WHITE, false);
        for (String line : new String[]{String.join(", ", facts), when.getString(), stateText.getString()}) {
            if (line.isEmpty()) continue;
            ty += 10;
            g.drawString(font, Ore.fit(font, line, tw), tx, ty, Ore.MUTED, false);
        }
        if (Ore.inside(mx, my, x, y, bx - x, ROW)) setTooltipForNextRenderPass(details(world, about, uploaded, stateText));
    }

    /** Everything known about a world, for the hover text. */
    private List<FormattedCharSequence> details(WorldSync.World world, WorldPreview about, long uploaded, Component state) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.literal(world.name()));
        lines.add(state);
        if (about.played() > 0) lines.add(played(about));
        if (!about.mode().isEmpty()) lines.add(mode(about));
        if (about.day() > 0) lines.add(Component.translatable("chainlink.sync.day", about.day()));
        if (!about.version().isEmpty()) lines.add(Component.literal("Minecraft " + about.version()));
        if (world.folder() != null && about.size() > 0) lines.add(Component.translatable("chainlink.sync.size", WorldCopies.size(about.size())));
        if (about.lastPlayed() > 0) lines.add(Component.translatable("chainlink.sync.last_played", when(about.lastPlayed())));
        if (uploaded > 0) {
            String by = world.file().notes().getOrDefault(SyncRecord.UPLOADED_BY, "");
            lines.add(by.isEmpty() ? Component.translatable("chainlink.sync.uploaded", when(uploaded))
                    : Component.translatable("chainlink.sync.uploaded_from", when(uploaded), by));
            lines.add(Component.translatable("chainlink.sync.drive_size", WorldCopies.size(world.file().size())));
        }
        List<FormattedCharSequence> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Component line = i == 0 ? lines.get(i) : lines.get(i).copy().withStyle(ChatFormatting.GRAY);
            out.addAll(font.split(line, 260));
        }
        return out;
    }

    private static Component played(WorldPreview about) {
        long minutes = about.played() / 60;
        return minutes < 60 ? Component.translatable("chainlink.sync.played.minutes", minutes)
                : Component.translatable("chainlink.sync.played.hours", minutes / 60, minutes % 60);
    }

    private static Component mode(WorldPreview about) {
        return Component.translatable("selectWorld.gameMode." + about.mode());
    }

    private static String when(long at) {
        return CopiesScreen.when(Instant.ofEpochMilli(at));
    }

    /** A button that ends at {@code right}. Returns where the next one ends. */
    private int right(GuiGraphics g, int mx, int my, int right, int y, String key, Ore.Style style, Runnable action) {
        Component label = Component.translatable("chainlink.sync." + key);
        int w = font.width(label) + 14;
        button(g, mx, my, right - w, y + (ROW - 18) / 2, w, label, style, action);
        return right - w - 4;
    }

    private void confirmStop(WorldSync.World world) {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            if (yes) WorldSync.turnOff(world.folder());
            minecraft.setScreen(this);
        }, Component.translatable("chainlink.sync.stop.title", world.name()), Component.translatable("chainlink.sync.stop.body"),
                Component.translatable("chainlink.sync.stop"), Component.translatable("gui.cancel")));
    }

    private void confirmTrash(WorldSync.World world) {
        minecraft.setScreen(new ConfirmScreen(yes -> {
            minecraft.setScreen(this);
            if (yes) WorldSync.trash(world.file(), this::reload);
        }, Component.translatable("chainlink.sync.delete.title", world.name()), Component.translatable("chainlink.sync.delete.body")));
    }

    private void button(GuiGraphics g, int mx, int my, int x, int y, int w, Component label, Ore.Style style, Runnable action) {
        Ore.button(g, font, x, y, w, 18, label, style, Ore.inside(mx, my, x, y, w, 18), true);
        hits.add(new Hit(x, y, w, 18, action));
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        if (button == 0) {
            for (Hit hit : List.copyOf(hits)) {
                if (!Ore.inside(mx, my, hit.x(), hit.y(), hit.w(), hit.h())) continue;
                minecraft.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                hit.action().run();
                return true;
            }
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double dx, double dy) {
        scroll = Math.max(0, scroll - (int) Math.signum(dy));
        return true;
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        // drawn in render()
    }

    @Override
    public void onClose() {
        GoogleAccount.cancelSignIn();
        minecraft.setScreen(parent);
    }
}
