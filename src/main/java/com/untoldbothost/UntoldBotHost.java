
package com.untoldbothost;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

public final class UntoldBotHost extends JavaPlugin implements CommandExecutor {

    private static final int DEFAULT_PORT = 45216;
    private static final String DEFAULT_PUBLIC_ADDRESS = "51.79.96.45";
    private static final long TOKEN_LIFETIME_SECONDS = 600L;

    private volatile HttpServer server;
    private volatile String activeToken;
    private volatile Instant tokenExpiresAt;

    private Path botsDirectory;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        botsDirectory = getDataFolder()
                .toPath()
                .resolve("bots")
                .toAbsolutePath()
                .normalize();

        try {
            Files.createDirectories(botsDirectory);
        } catch (IOException e) {
            getLogger().severe(
                    "Could not create bots directory: " + e.getMessage()
            );
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        if (getCommand("web") == null) {
            getLogger().severe("Command 'web' is missing from plugin.yml!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        getCommand("web").setExecutor(this);

        getLogger().info("UntoldBotHost enabled.");
        getLogger().info("Web manager port: " +
                getConfig().getInt("web.port", DEFAULT_PORT));
    }

    @Override
    public void onDisable() {
        stopPanel();
    }

    @Override
    public boolean onCommand(
            CommandSender sender,
            Command command,
            String label,
            String[] args
    ) {
        if (!sender.hasPermission("untoldbothost.admin")) {
            sender.sendMessage(
                    Component.text(
                            "You do not have permission.",
                            NamedTextColor.RED
                    )
            );
            return true;
        }

        if (args.length != 1) {
            sender.sendMessage(
                    Component.text(
                            "Usage: /web <manager|status|close>",
                            NamedTextColor.YELLOW
                    )
            );
            return true;
        }

        switch (args[0].toLowerCase()) {
            case "manager" -> openManager(sender);
            case "status" -> showStatus(sender);
            case "close" -> {
                stopPanel();
                sender.sendMessage(
                        Component.text(
                                "Panel stopped. Access token revoked.",
                                NamedTextColor.GREEN
                        )
                );
            }
            default -> sender.sendMessage(
                    Component.text(
                            "Usage: /web <manager|status|close>",
                            NamedTextColor.YELLOW
                    )
            );
        }

        return true;
    }

    private void openManager(CommandSender sender) {
        try {
            if (server == null) {
                int port = getConfig().getInt(
                        "web.port",
                        DEFAULT_PORT
                );

                // Listen on all network interfaces.
                // This is required for external IP access.
                server = HttpServer.create(
                        new InetSocketAddress("0.0.0.0", port),
                        0
                );

                server.createContext("/", this::handleRequest);

                ThreadFactory factory = task -> {
                    Thread thread = new Thread(
                            task,
                            "UntoldBotHost-Web"
                    );
                    thread.setDaemon(true);
                    return thread;
                };

                server.setExecutor(
                        Executors.newFixedThreadPool(2, factory)
                );

                server.start();

                getLogger().info(
                        "Web panel listening on port " + port
                );
            }

            activeToken = createToken();

            tokenExpiresAt = Instant.now()
                    .plusSeconds(TOKEN_LIFETIME_SECONDS);

            int port = server.getAddress().getPort();

            String publicAddress = getConfig().getString(
                    "web.public-address",
                    DEFAULT_PUBLIC_ADDRESS
            );

            String url = "http://" + publicAddress
                    + ":" + port
                    + "/?token=" + activeToken;

            sender.sendMessage(
                    Component.text(
                            "UntoldBotHost temporary panel is ready: ",
                            NamedTextColor.GREEN
                    ).append(
                            Component.text(
                                    "OPEN PANEL",
                                    NamedTextColor.AQUA
                            ).clickEvent(
                                    ClickEvent.openUrl(url)
                            )
                    )
            );

            sender.sendMessage(
                    Component.text(
                            "Address: http://" + publicAddress + ":" + port,
                            NamedTextColor.GRAY
                    )
            );

            sender.sendMessage(
                    Component.text(
                            "Access expires in 10 minutes. Do not share this link.",
                            NamedTextColor.YELLOW
                    )
            );

        } catch (IOException e) {
            sender.sendMessage(
                    Component.text(
                            "Could not start panel: " + e.getMessage(),
                            NamedTextColor.RED
                    )
            );

            getLogger().warning(
                    "Panel start failed: " + e.getMessage()
            );
        }
    }

    private void showStatus(CommandSender sender) {
        if (server == null) {
            sender.sendMessage(
                    Component.text(
                            "Panel: OFFLINE",
                            NamedTextColor.RED
                    )
            );
            return;
        }

        boolean valid = activeToken != null
                && tokenExpiresAt != null
                && Instant.now().isBefore(tokenExpiresAt);

        sender.sendMessage(
                Component.text(
                        "Panel: RUNNING on port "
                                + server.getAddress().getPort(),
                        NamedTextColor.GREEN
                )
        );

        sender.sendMessage(
                Component.text(
                        "Temporary access: "
                                + (valid ? "ACTIVE" : "EXPIRED"),
                        NamedTextColor.YELLOW
                )
        );
    }

    private void stopPanel() {
        activeToken = null;
        tokenExpiresAt = null;

        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    private String createToken() {
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private boolean isValidToken(String supplied) {
        String expected = activeToken;
        Instant expiry = tokenExpiresAt;

        if (expected == null || supplied == null || expiry == null) {
            return false;
        }

        if (!Instant.now().isBefore(expiry)) {
            return false;
        }

        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8)
        );
    }

    private void handleRequest(HttpExchange exchange)
            throws IOException {

        try {
            if (!"GET".equalsIgnoreCase(
                    exchange.getRequestMethod()
            )) {
                send(
                        exchange,
                        405,
                        "text/plain; charset=utf-8",
                        "Read-only panel. Only GET is allowed."
                );
                return;
            }

            String supplied = queryParameter(
                    exchange.getRequestURI().getRawQuery(),
                    "token"
            );

            if (!isValidToken(supplied)) {
                send(
                        exchange,
                        401,
                        "text/html; charset=utf-8",
                        page(
                                "Access denied",
                                "<h2>Access denied or expired</h2>"
                                        + "<p>Run <code>/web manager</code> "
                                        + "in Minecraft to create a new link.</p>"
                        )
                );
                return;
            }

            send(
                    exchange,
                    200,
                    "text/html; charset=utf-8",
                    dashboard()
            );

        } catch (Exception e) {
            getLogger().warning(
                    "Panel request failed: " + e.getMessage()
            );

            send(
                    exchange,
                    500,
                    "text/plain; charset=utf-8",
                    "Internal panel error."
            );

        } finally {
            exchange.close();
        }
    }

    private String dashboard() throws IOException {
        StringBuilder rows = new StringBuilder();

        try (var stream = Files.list(botsDirectory)) {
            var paths = stream.sorted().toList();

            if (paths.isEmpty()) {
                rows.append(
                        "<tr><td colspan='3' class='muted'>"
                                + "No bot projects found. "
                                + "Create a folder inside "
                                + "plugins/UntoldBotHost/bots/."
                                + "</td></tr>"
                );
            } else {
                for (Path path : paths) {
                    if (Files.isSymbolicLink(path)) {
                        continue;
                    }

                    String name = escape(
                            path.getFileName().toString()
                    );

                    boolean directory = Files.isDirectory(
                            path,
                            LinkOption.NOFOLLOW_LINKS
                    );

                    rows.append("<tr><td>")
                            .append(directory ? "📁 " : "📄 ")
                            .append(name)
                            .append("</td><td>")
                            .append(directory ? "Folder" : "File")
                            .append("</td><td>")
                            .append(directory ? "Bot project" : "Stored file")
                            .append("</td></tr>");
                }
            }
        }

        String body = """
                <header>
                  <div class="brand">UN<span>TOLD</span> BOT HOST</div>
                  <div class="pill">REMOTE TEST · v0.1.1</div>
                </header>

                <main>
                  <section class="hero">
                    <p class="eyebrow">CONTROL CENTER</p>
                    <h1>Your bot workspace.</h1>
                    <p class="muted">
                      Welcome to UntoldBotHost.
                      Your bot workspace is displayed below.
                    </p>
                  </section>

                  <section class="stats">
                    <article>
                      <small>RUNTIME ENGINE</small>
                      <strong>Coming next</strong>
                    </article>
                    <article>
                      <small>BOT PROJECTS</small>
                      <strong>Read-only view</strong>
                    </article>
                    <article>
                      <small>ACCESS</small>
                      <strong>Temporary token</strong>
                    </article>
                  </section>

                  <section class="panel">
                    <div class="panel-title">
                      <div>
                        <p class="eyebrow">STORAGE</p>
                        <h2>Bot files</h2>
                      </div>
                      <span class="pill">
                        plugins/UntoldBotHost/bots
                      </span>
                    </div>

                    <table>
                      <thead>
                        <tr>
                          <th>Name</th>
                          <th>Type</th>
                          <th>Details</th>
                        </tr>
                      </thead>
                      <tbody>
                """ + rows + """
                      </tbody>
                    </table>
                  </section>

                  <section class="notice">
                    <b>Testing mode</b>
                    <p>
                      This panel only displays folder and file names.
                      Upload, edit, delete and bot execution are disabled.
                    </p>
                  </section>
                </main>

                <footer>
                  UntoldBotHost · Temporary HTTP testing
                </footer>
                """;

        return page("UntoldBotHost Manager", body);
    }

    private String page(String title, String body) {
        return """
                <!doctype html>
                <html lang="en">
                <head>
                  <meta charset="utf-8">
                  <meta name="viewport"
                        content="width=device-width,initial-scale=1">
                  <meta name="referrer" content="no-referrer">
                  <title>""" + escape(title) + """
                  </title>

                  <style>
                    * {
                      box-sizing: border-box;
                    }

                    body {
                      margin: 0;
                      background: #090d12;
                      color: #edf2f7;
                      font: 15px Inter, Segoe UI, Arial, sans-serif;
                    }

                    header {
                      min-height: 72px;
                      border-bottom: 1px solid #202a35;
                      display: flex;
                      align-items: center;
                      justify-content: space-between;
                      padding: 15px max(5vw, 22px);
                    }

                    .brand {
                      font-weight: 900;
                      letter-spacing: 2px;
                    }

                    .brand span {
                      color: #8ca8ff;
                    }

                    .pill {
                      border: 1px solid #2a3544;
                      border-radius: 30px;
                      padding: 8px 12px;
                      color: #aab7c7;
                      font-size: 11px;
                      letter-spacing: 1px;
                    }

                    main {
                      max-width: 1050px;
                      margin: 45px auto;
                      padding: 0 22px;
                    }

                    .hero {
                      padding: 30px 0;
                    }

                    .eyebrow {
                      color: #8ca8ff;
                      font-size: 11px;
                      letter-spacing: 2px;
                      font-weight: 800;
                    }

                    h1 {
                      font-size: clamp(35px, 6vw, 58px);
                      margin: 8px 0;
                    }

                    h2 {
                      margin: 5px 0 0;
                    }

                    .muted {
                      color: #9aa8b8;
                      line-height: 1.6;
                    }

                    .stats {
                      display: grid;
                      grid-template-columns: repeat(3, 1fr);
                      gap: 14px;
                      margin: 20px 0;
                    }

                    .stats article,
                    .panel,
                    .notice {
                      background: #101720;
                      border: 1px solid #202d3b;
                      border-radius: 15px;
                      padding: 20px;
                    }

                    .stats small {
                      display: block;
                      color: #8c9bad;
                      font-size: 10px;
                      letter-spacing: 1.5px;
                    }

                    .stats strong {
                      display: block;
                      margin-top: 10px;
                      font-size: 18px;
                    }

                    .panel-title {
                      display: flex;
                      align-items: center;
                      justify-content: space-between;
                      gap: 12px;
                      margin-bottom: 20px;
                    }

                    table {
                      width: 100%;
                      border-collapse: collapse;
                      text-align: left;
                    }

                    th,
                    td {
                      padding: 14px 10px;
                      border-top: 1px solid #253140;
                      overflow-wrap: anywhere;
                    }

                    th {
                      color: #8998aa;
                      font-size: 11px;
                      text-transform: uppercase;
                      letter-spacing: 1px;
                    }

                    .notice {
                      margin-top: 18px;
                      color: #c7d2df;
                    }

                    .notice p {
                      color: #9aa8b8;
                      line-height: 1.6;
                    }

                    footer {
                      text-align: center;
                      padding: 25px;
                      color: #667587;
                      font-size: 12px;
                    }

                    @media(max-width: 650px) {
                      .stats {
                        grid-template-columns: 1fr;
                      }

                      .panel-title {
                        align-items: flex-start;
                        flex-direction: column;
                      }

                      table {
                        font-size: 12px;
                      }
                    }
                  </style>
                </head>
                <body>
                """ + body + """
                </body>
                </html>
                """;
    }

    private static String queryParameter(
            String query,
            String wanted
    ) {
        if (query == null) {
            return null;
        }

        for (String pair : query.split("&")) {
            String[] parts = pair.split("=", 2);

            if (parts.length == 2
                    && parts[0].equals(wanted)) {
                return URLDecoder.decode(
                        parts[1],
                        StandardCharsets.UTF_8
                );
            }
        }

        return null;
    }

    private static String escape(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }

    private static void send(
            HttpExchange exchange,
            int status,
            String contentType,
            String content
    ) throws IOException {

        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);

        exchange.getResponseHeaders().set(
                "Content-Type",
                contentType
        );

        exchange.getResponseHeaders().set(
                "Cache-Control",
                "no-store"
        );

        exchange.getResponseHeaders().set(
                "X-Content-Type-Options",
                "nosniff"
        );

        exchange.getResponseHeaders().set(
                "X-Frame-Options",
                "DENY"
        );

        exchange.getResponseHeaders().set(
                "Referrer-Policy",
                "no-referrer"
        );

        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
