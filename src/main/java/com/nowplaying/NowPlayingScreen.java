package com.nowplaying;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

import java.util.List;

/**
 * Mouse mode (H): frees the cursor so the Spotify player can be clicked, dragged and resized,
 * and the queue/search dropdown used. Its settings live in the central J menu (the card's sliders icon opens it).
 * Mouse and keys are read straight from GLFW so this does not depend on Minecraft's screen-input signatures.
 */
public class NowPlayingScreen extends Screen {
    private static final int D_NONE = 0, D_MOVE = 1, D_RESIZE = 2;

    private final PlayerUi ui;
    private final Settings st;
    private final SpotifyService sp;

    private TextFieldWidget field;
    private String keepText = "";

    private boolean prevDown = true, keysInit = false;
    private boolean prevJ, prevH, prevEnter;
    private int drag = D_NONE;
    private float dragDX, dragDY;
    private boolean dirty = false;
    private String lastText = "";
    private long changedAt = 0;

    public NowPlayingScreen(PlayerUi ui, Settings st, SpotifyService sp) {
        super(Text.literal("Now Playing"));
        this.ui = ui;
        this.st = st;
        this.sp = sp;
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    protected void init() {
        if (field != null) keepText = field.getText();
        field = new TextFieldWidget(this.textRenderer, 0, 0, 100, 12, Text.literal("Search"));
        field.setDrawsBackground(false);
        field.setMaxLength(80);
        field.setText(keepText);
        field.visible = false;
        this.addDrawableChild(field);
    }

    public void removed() {
        st.save();
        NowPlayingClient.STREAM.save();
    }

    // The default background would blur the game; we want it fully visible.
    public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        MinecraftClient mc = MinecraftClient.getInstance();
        long win = mc.getWindow().getHandle();
        int jKey = NowPlayingClient.keyCode(NowPlayingClient.settingsKey);
        int hKey = NowPlayingClient.keyCode(NowPlayingClient.mouseKey);

        boolean down = GLFW.glfwGetMouseButton(win, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
        boolean jd = jKey >= 0 && GLFW.glfwGetKey(win, jKey) == GLFW.GLFW_PRESS;
        boolean hd = hKey >= 0 && GLFW.glfwGetKey(win, hKey) == GLFW.GLFW_PRESS;
        boolean enter = GLFW.glfwGetKey(win, GLFW.GLFW_KEY_ENTER) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(win, GLFW.GLFW_KEY_KP_ENTER) == GLFW.GLFW_PRESS;
        if (!keysInit) { keysInit = true; prevJ = jd; prevH = hd; prevEnter = enter; prevDown = true; }

        boolean typing = field != null && field.isFocused() && field.visible;
        boolean pressed = down && !prevDown, released = !down && prevDown;
        boolean jEdge = jd && !prevJ, hEdge = hd && !prevH, enterEdge = enter && !prevEnter;
        prevDown = down; prevJ = jd; prevH = hd; prevEnter = enter;

        // keys (ignored while typing a search so J and H can be typed)
        if (!typing) {
            if (jEdge) { mc.setScreen(new ConfigScreen(ConfigScreen.Page.SPOTIFY)); return; }
            if (hEdge) { close(); return; }
        }

        if (pressed) onPress(mouseX, mouseY);
        else if (down && drag != D_NONE) onDrag(mouseX, mouseY);
        if (released) {
            drag = D_NONE;
            if (dirty) { st.save(); NowPlayingClient.STREAM.save(); dirty = false; }
        }

        // search box: Enter searches right away; a pause in typing also searches
        String text = field.getText();
        ui.searchText = text;
        ui.searchFocused = typing;
        if (!text.equals(lastText)) { lastText = text; changedAt = System.currentTimeMillis(); }
        if (ui.tab == 1 && typing) {
            String q = text.trim();
            if (enterEdge && !q.isEmpty()) {
                sp.search(q);
            } else if (q.length() >= 2 && !q.equals(sp.lastQuery) && System.currentTimeMillis() - changedAt > 900) {
                sp.search(q);
            }
        }

        ui.render(ctx, mc, mouseX, mouseY, true);
        boolean showField = ui.searchVisible();
        field.visible = showField;
        if (showField) {
            field.setX(Math.round(ui.fieldX()));
            field.setY(Math.round(ui.fieldY() + (ui.fieldH() - 12) / 2f));
            field.setWidth(Math.max(40, Math.round(ui.fieldW())));
            field.render(ctx, mouseX, mouseY, delta);
        } else if (field.isFocused()) {
            field.setFocused(false);
            this.setFocused(null);
        }
        if (!st.visibleNow()) {
            Gfx.textCentered(ctx, mc.textRenderer, "The Spotify player is hidden - press J to show it", this.width / 2f, this.height / 2f, 1f, 0xFFFFFFFF);
        }
    }

    public boolean mouseScrolled(double mouseX, double mouseY, double horizontalAmount, double verticalAmount) {
        int h = ui.hit((float) mouseX, (float) mouseY);
        if (h == PlayerUi.H_ROW || h == PlayerUi.H_PANEL || h == PlayerUi.H_FIELD) {
            ui.scrollBy(verticalAmount > 0 ? -1 : 1);
            return true;
        }
        return false;
    }

    /** Switch from the automatic spot/size to a saved one at the card's current place. */
    private void pin() {
        if (!st.customPos) {
            st.customPos = true;
            st.posX = Math.round(ui.px);
            st.posY = Math.round(ui.py);
            st.setScaleNow(ui.s);
        }
    }

    private void focusField(boolean on) {
        field.setFocused(on);
        this.setFocused(on ? field : null);
    }

    private void onPress(float mx, float my) {
        int h = st.visibleNow() ? ui.hit(mx, my) : PlayerUi.H_NONE;
        if (h != PlayerUi.H_FIELD) focusField(false);
        switch (h) {
            case PlayerUi.H_PREV -> sp.previous();
            case PlayerUi.H_NEXT -> sp.next();
            case PlayerUi.H_PLAY -> sp.togglePlay();
            case PlayerUi.H_GEAR -> MinecraftClient.getInstance().setScreen(new ConfigScreen(ConfigScreen.Page.SPOTIFY));
            case PlayerUi.H_ARROW -> {
                ui.expanded = !ui.expanded;
                if (ui.expanded) ui.onExpand();
            }
            case PlayerUi.H_TAB_Q -> { ui.tab = 0; sp.refreshQueue(true); }
            case PlayerUi.H_TAB_S -> ui.tab = 1;
            case PlayerUi.H_SHUFFLE -> sp.setShuffle(!sp.shuffle);
            case PlayerUi.H_REPEAT -> sp.cycleRepeat();
            case PlayerUi.H_FIELD -> focusField(true);
            case PlayerUi.H_ROW -> {
                List<Track> list = ui.currentList();
                int idx = ui.currentScroll() + ui.hitRow;
                if (idx >= 0 && idx < list.size()) {
                    Track t = list.get(idx);
                    if (!t.uri().isEmpty()) {
                        sp.playUri(t.uri());
                        sp.toast("Playing: " + t.name());
                    }
                }
            }
            case PlayerUi.H_RESIZE -> {
                pin();
                drag = D_RESIZE;
                dragDX = (mx - ui.px) - PlayerUi.W * ui.s;
            }
            case PlayerUi.H_CARD -> {
                if (st.editMode && !st.locked) {
                    pin();
                    drag = D_MOVE;
                    dragDX = mx - ui.px;
                    dragDY = my - ui.py;
                }
            }
            default -> { }
        }
    }

    private void onDrag(float mx, float my) {
        if (drag == D_MOVE) {
            float cw = PlayerUi.W * ui.s, ch = PlayerUi.H * ui.s;
            st.posX = Math.round(Gfx.clamp(mx - dragDX, 0, Math.max(0, this.width - cw)));
            st.posY = Math.round(Gfx.clamp(my - dragDY, 0, Math.max(0, this.height - ch)));
            dirty = true;
        } else if (drag == D_RESIZE) {
            float ns = (mx - dragDX - ui.px) / PlayerUi.W;
            ns = Math.min(ns, (this.width - ui.px) / PlayerUi.W);
            ns = Math.min(ns, (this.height - ui.py) / PlayerUi.H);
            st.setScaleNow(Gfx.clamp(ns, Settings.MIN_SCALE, Settings.MAX_SCALE));
            dirty = true;
        }
    }
}
