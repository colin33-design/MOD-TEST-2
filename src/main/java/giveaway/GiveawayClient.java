package giveaway;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ResolvableProfile;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

public class GiveawayClient implements ClientModInitializer {
    // Kept here so entries survive closing the menu
    static final Map<String, String> entries = new LinkedHashMap<>();   // Twitch name -> Minecraft name
    static final List<Fighter> fighters = new ArrayList<>();
    static final Random random = new Random();
    static String channel = "", status = "Not connected", game = null, winner = null;
    static volatile Socket socket;
    static Fighter doomed;
    static int ticks, fall;

    static class Fighter {
        final String name;
        final ItemStack head = new ItemStack(Items.PLAYER_HEAD);
        int col, row;
        Fighter(String name) {
            this.name = name;
            head.set(DataComponents.PROFILE, ResolvableProfile.createUnresolved(name));
        }
    }

    @Override
    public void onInitializeClient() {
        KeyMapping key = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("Open Giveaway Menu", InputConstants.KEY_J, KeyMapping.Category.MISC));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) client.gui.setScreen(new Menu());
        });
    }

    static void add(String viewer, String name) {
        if (game != null || entries.size() >= 60) return;
        if (entries.values().stream().anyMatch(name::equalsIgnoreCase)) return;
        entries.put(viewer, name);
        fighters.clear();
        entries.values().forEach(n -> fighters.add(new Fighter(n)));
        arrange();
    }

    static void arrange() {
        for (int i = 0; i < fighters.size(); i++) {
            fighters.get(i).col = i % 10;
            fighters.get(i).row = i / 10;
        }
    }

    // Reads Twitch chat anonymously: no password needed
    static void connect() {
        Socket old = socket;
        socket = null;
        try { if (old != null) old.close(); } catch (IOException ignored) {}
        if (old != null) { status = "Not connected"; return; }
        String name = channel.trim().toLowerCase(Locale.ROOT);
        if (!name.matches("\\w{3,25}")) { status = "Type your channel name"; return; }
        status = "Connecting...";
        Minecraft client = Minecraft.getInstance();
        Thread thread = new Thread(() -> {
            Socket mine = null;
            try (Socket s = SSLSocketFactory.getDefault().createSocket("irc.chat.twitch.tv", 6697)) {
                mine = s;
                socket = s;
                var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
                var out = new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8);
                out.write("NICK justinfan" + (10000 + random.nextInt(80000)) + "\r\nJOIN #" + name + "\r\n");
                out.flush();
                client.execute(() -> status = "Reading chat: " + name);
                var join = Pattern.compile("^:(\\w+)!\\S+ PRIVMSG #\\S+ :!join\\s+(\\w{3,16})\\b");
                String line;
                while ((line = in.readLine()) != null) {
                    if (line.startsWith("PING")) {
                        out.write("PONG :tmi.twitch.tv\r\n");
                        out.flush();
                    }
                    var m = join.matcher(line);
                    if (m.find()) {
                        String viewer = m.group(1), mc = m.group(2);
                        client.execute(() -> add(viewer, mc));
                    }
                }
            } catch (IOException ignored) {
            }
            if (mine == null || socket == mine) {
                client.execute(() -> { socket = null; status = "Connection lost"; });
            }
        }, "giveaway-twitch");
        thread.setDaemon(true);
        thread.start();
    }

    static class Menu extends Screen {
        Menu() { super(Component.literal("Cory33op's Giveaways")); }

        @Override
        protected void init() {
            int mid = width / 2;
            EditBox box = new EditBox(font, mid - 150, 20, 140, 18, Component.literal("Twitch channel"));
            box.setValue(channel);
            box.setResponder(v -> channel = v);
            addRenderableWidget(box);
            button("Connect / Stop", mid - 5, 19, 90, () -> connect());
            button("Clear", mid + 90, 19, 60, () -> {
                entries.clear(); fighters.clear(); game = null; winner = null; doomed = null;
            });
            button("King of the Hill", mid - 150, 41, 95, () -> start("hill"));
            button("Floor is Lava", mid - 50, 41, 95, () -> start("lava"));
            button("Parkour", mid + 50, 41, 100, () -> start("parkour"));
            button("Add test players", mid - 50, height - 24, 100, () -> {
                add("test1", "Steve"); add("test2", "Alex"); add("test3", "Notch");
            });
        }

        private void button(String label, int x, int y, int w, Runnable action) {
            addRenderableWidget(Button.builder(Component.literal(label), b -> action.run())
                .bounds(x, y, w, 20).build());
        }

        private void start(String chosen) {
            if (entries.size() < 2) return;
            fighters.clear();
            entries.values().forEach(n -> fighters.add(new Fighter(n)));
            Collections.shuffle(fighters);
            arrange();
            game = chosen; winner = null; doomed = null; ticks = 0;
        }

        // One random player at a time goes out, so everyone has the same chance
        @Override
        public void tick() {
            ticks++;
            if (game == null || winner != null) return;
            if (doomed == null && ticks % 30 == 0) {
                doomed = fighters.get(random.nextInt(fighters.size()));
                fall = 0;
            } else if (doomed != null && ++fall >= 20) {
                fighters.remove(doomed);
                doomed = null;
                if (fighters.size() == 1) { winner = fighters.get(0).name; game = null; }
            }
        }

        @Override
        public boolean isPauseScreen() { return false; }

        @Override
        public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
            super.extractRenderState(g, mouseX, mouseY, delta);
            int left = width / 2 - 150, top = 78, bottom = height - 30;
            g.centeredText(font, "Viewers type: !join MinecraftName", width / 2, 6, 0xFFFFFFFF);
            g.centeredText(font, status + "  |  Players: " + fighters.size(), width / 2, 66, 0xFFAAAAAA);
            boolean lava = "lava".equals(game);
            g.fill(left, top, left + 300, bottom, lava ? 0xFF5A1E00 : 0xC0202030);
            if ("hill".equals(game)) g.fill(left + 90, top + 20, left + 210, bottom - 20, 0xFF8A7020);
            int gap = Math.max(16, (bottom - top - 24) / 6);
            for (Fighter f : fighters) {
                int x = left + 8 + f.col * 29, y = top + 6 + f.row * gap;
                int out = f == doomed ? fall : 0;
                if ("hill".equals(game)) {
                    x += (ticks / 4 + f.col) % 3 - 1 + (f.col < 5 ? -out * 8 : out * 8);
                } else if (lava) {
                    g.fill(x - 3, y + 16, x + 19, y + 19, out > 0 ? 0xFFFF6600 : 0xFF888888);
                    y += out / 2;
                } else if ("parkour".equals(game)) {
                    g.fill(x - 2, y + 17, x + 18, y + 20, 0xFF888888);
                    y += out * 4 - (int) (Math.abs(Math.sin((ticks + f.col * 3) * 0.3)) * 5);
                }
                g.item(f.head, x, y);
                if (fighters.size() <= 10) g.centeredText(font, f.name, x + 8, y + 22, 0xFFFFFFFF);
            }
            if (winner != null) {
                g.centeredText(font, "WINNER: " + winner + "!", width / 2, bottom - 14, 0xFFFFFF55);
            }
        }
    }
}
