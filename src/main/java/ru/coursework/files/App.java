package ru.coursework.files;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;

public final class App {
    private App() {}

    public static void main(String[] args) throws Exception {
        int port = args.length == 0 ? 8090 : Integer.parseInt(args[0]);
        Path data = Path.of(System.getenv().getOrDefault("FILESHARE_DATA", "data"));
        Files.createDirectories(data);
        Store store = new Store(data.resolve("fileshare.sqlite"), new String(resource("schema.sql"), StandardCharsets.UTF_8));
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 32);
        var executor = Executors.newFixedThreadPool(8);
        server.setExecutor(executor);
        server.createContext("/", new Controller(store));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            executor.shutdownNow();
        }));
        server.start();
        System.out.println("Папка: http://127.0.0.1:" + server.getAddress().getPort());
    }

    static byte[] resource(String name) throws IOException {
        try (var input = App.class.getResourceAsStream("/" + name)) {
            if (input == null) throw new IOException("Missing resource: " + name);
            return input.readAllBytes();
        }
    }
}
