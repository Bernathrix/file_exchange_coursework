package ru.coursework.files;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

final class Controller implements HttpHandler {
    static final int MAX_FILE_SIZE = 16 * 1024 * 1024;
    static final int USER_QUOTA = 100 * 1024 * 1024;
    private static final int SESSION_SECONDS = 7 * 24 * 60 * 60;
    private static final int MAX_FORM = 4096;
    private static final String COOKIE = "papka_session";
    private static final Pattern LOGIN = Pattern.compile("[a-z0-9][a-z0-9_.-]{2,23}");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Pattern FILE_ID = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private final Store store;
    private final String dummyHash = Security.passwordHash(Security.token());
    private final byte[] css;
    private final byte[] script;

    Controller(Store store) throws IOException {
        this.store = store;
        css = App.resource("web/styles.css");
        script = App.resource("web/app.js");
    }

    @Override
    public void handle(HttpExchange request) throws IOException {
        try {
            var headers = request.getResponseHeaders();
            headers.set("Cache-Control", "no-store");
            headers.set("X-Content-Type-Options", "nosniff");
            headers.set("Referrer-Policy", "same-origin");
            headers.set("Content-Security-Policy",
                    "default-src 'none'; style-src 'self'; script-src 'self'; connect-src 'self'; "
                    + "img-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'");
            verifyRequest(request);
            route(request);
        } catch (Failure failure) {
            error(request, failure.status, failure.getMessage());
        } catch (SQLException failure) {
            System.err.println("Database operation failed: " + failure.getClass().getSimpleName());
            error(request, 500, "Не удалось сохранить или получить данные. Повторите попытку.");
        } finally {
            request.close();
        }
    }

    private void route(HttpExchange x) throws IOException, SQLException, Failure {
        String path = x.getRequestURI().getPath();
        String method = x.getRequestMethod();
        if (path.equals("/assets/styles.css") && method.equals("GET")) {
            respond(x, 200, "text/css; charset=utf-8", css);
            return;
        }
        if (path.equals("/assets/app.js") && method.equals("GET")) {
            respond(x, 200, "text/javascript; charset=utf-8", script);
            return;
        }
        String[] parts = path.split("/", -1);
        if (parts.length >= 3 && parts[1].equals("s")) {
            publicShare(x, parts);
            return;
        }

        String cookie = cookie(x);
        Store.Session session = cookie == null ? null : store.session(Security.digest(cookie), now());
        if (path.equals("/") && method.equals("GET")) {
            redirect(x, session == null ? "/login" : "/files");
            return;
        }
        if (path.equals("/login") || path.equals("/register")) {
            account(x, session, path.equals("/register"));
            return;
        }
        if (session == null) {
            if (path.equals("/api/files")) throw new Failure(401, "Войдите в аккаунт, чтобы загрузить файл.");
            redirect(x, "/login");
            return;
        }
        if (method.equals("GET") && path.equals("/files")) {
            var query = decodeParameters(x.getRequestURI().getRawQuery());
            String search = query.getOrDefault("q", "").strip();
            if (search.length() > 100) search = search.substring(0, 100);
            html(x, 200, Views.files(session, store.files(session.userId()), search, query.get("notice")));
        } else if (method.equals("GET") && path.equals("/links")) {
            var query = decodeParameters(x.getRequestURI().getRawQuery());
            html(x, 200, Views.links(session, store.links(session.userId()), now(),
                    store.usedBytes(session.userId()), query.get("notice")));
        } else if (method.equals("POST") && path.equals("/logout")) {
            requireCsrf(session, form(x).get("csrf"));
            store.removeSession(Security.digest(cookie));
            setCookie(x, "", 0);
            redirect(x, "/login");
        } else if (method.equals("POST") && path.equals("/api/files")) {
            upload(x, session);
        } else if (parts.length == 4 && parts[1].equals("files") && FILE_ID.matcher(parts[2]).matches()) {
            fileAction(x, session, parts[2], parts[3]);
        } else if (parts.length == 4 && method.equals("POST") && parts[1].equals("links")
                && TOKEN.matcher(parts[2]).matches() && parts[3].equals("revoke")) {
            requireCsrf(session, form(x).get("csrf"));
            if (!store.revokeLink(session.userId(), parts[2])) throw missing();
            redirect(x, "/links?notice=revoked");
        } else {
            throw missing();
        }
    }

    private void account(HttpExchange x, Store.Session session, boolean register)
            throws IOException, SQLException, Failure {
        if (session != null) {
            redirect(x, "/files");
            return;
        }
        if (x.getRequestMethod().equals("GET")) {
            html(x, 200, Views.account(register, "", null));
            return;
        }
        Map<String, String> input = form(x);
        String login = input.getOrDefault("login", "").strip().toLowerCase(Locale.ROOT);
        String password = input.getOrDefault("password", "");
        if (!LOGIN.matcher(login).matches() || password.length() < 8 || password.length() > 128) {
            html(x, 400, Views.account(register, login, "Проверьте логин и пароль. Требования указаны под полями."));
            return;
        }
        if (register && !store.register(login, Security.passwordHash(password), now())) {
            html(x, 409, Views.account(true, login, "Этот логин уже занят."));
            return;
        }
        Store.User user = store.user(login);
        if (!register && (!Security.passwordMatches(password, user == null ? dummyHash : user.passwordHash())
                || user == null)) {
            html(x, 401, Views.account(false, login, "Неверный логин или пароль."));
            return;
        }
        String token = Security.token();
        long time = now();
        store.createSession(Security.digest(token), user.id(), Security.token(), time, time + SESSION_SECONDS);
        setCookie(x, token, SESSION_SECONDS);
        redirect(x, "/files");
    }

    private void upload(HttpExchange x, Store.Session session) throws IOException, SQLException, Failure {
        requireCsrf(session, x.getRequestHeaders().getFirst("X-CSRF-Token"));
        if (!contentType(x).equals("application/octet-stream")) {
            throw new Failure(415, "Выберите файл для загрузки.");
        }
        String name = decode(x.getRequestHeaders().getFirst("X-File-Name"));
        if (name.isBlank() || name.length() > 180 || name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf((char) 92) >= 0 || name.codePoints().anyMatch(Character::isISOControl)) {
            throw new Failure(400, "Недопустимое имя файла.");
        }
        byte[] bytes = read(x, MAX_FILE_SIZE, "Файл превышает 16 МиБ.");
        if (!store.upload(UUID.randomUUID().toString(), session.userId(), name, bytes, now(), USER_QUOTA)) {
            throw new Failure(409, "Достигнут лимит хранилища в 100 МиБ.");
        }
        respond(x, 201, "text/plain; charset=utf-8", bytes("Файл загружен."));
    }

    private void fileAction(HttpExchange x, Store.Session session, String id, String action)
            throws IOException, SQLException, Failure {
        if (x.getRequestMethod().equals("GET") && action.equals("download")) {
            download(x, store.ownedDownload(session.userId(), id));
            return;
        }
        if (!x.getRequestMethod().equals("POST")) throw missing();
        var form = form(x);
        requireCsrf(session, form.get("csrf"));
        if (action.equals("remove")) {
            if (!store.removeFile(session.userId(), id)) throw missing();
            redirect(x, "/files?notice=removed");
        } else if (action.equals("share")) {
            long seconds = switch (form.getOrDefault("hours", "")) {
                case "1" -> 3600;
                case "24" -> 24 * 3600;
                case "168" -> 7 * 24 * 3600;
                default -> throw new Failure(400, "Выберите срок действия ссылки.");
            };
            long time = now();
            if (!store.createLink(session.userId(), id, Security.token(), time, time + seconds)) throw missing();
            redirect(x, "/links?notice=created");
        } else {
            throw missing();
        }
    }

    private void publicShare(HttpExchange x, String[] parts) throws IOException, SQLException, Failure {
        x.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        if (!x.getRequestMethod().equals("GET") || !TOKEN.matcher(parts[2]).matches()) throw missing();
        if (parts.length == 3) {
            Store.Link link = store.publicLink(parts[2], now());
            if (link == null) throw unavailableLink();
            html(x, 200, Views.publicLink(link));
        } else if (parts.length == 4 && parts[3].equals("download")) {
            Store.Download file = store.sharedDownload(parts[2], now());
            if (file == null) throw unavailableLink();
            download(x, file);
        } else {
            throw missing();
        }
    }

    private static void download(HttpExchange x, Store.Download file) throws IOException, Failure {
        if (file == null) throw missing();
        String encoded = URLEncoder.encode(file.name(), StandardCharsets.UTF_8).replace("+", "%20").replace("*", "%2A");
        x.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"download\"; filename*=UTF-8''" + encoded);
        respond(x, 200, "application/octet-stream", file.contents());
    }

    private static void verifyRequest(HttpExchange x) throws Failure {
        String host = x.getRequestHeaders().getFirst("Host");
        String suffix = x.getLocalAddress().getPort() == 80 ? "" : ":" + x.getLocalAddress().getPort();
        if (!("localhost" + suffix).equalsIgnoreCase(host) && !("127.0.0.1" + suffix).equals(host)) {
            throw new Failure(400, "Откройте приложение через локальный адрес.");
        }
        String method = x.getRequestMethod();
        if (!method.equals("GET") && !method.equals("POST")) {
            x.getResponseHeaders().set("Allow", "GET, POST");
            throw new Failure(405, "Этот метод не поддерживается.");
        }
        String origin = x.getRequestHeaders().getFirst("Origin");
        if (method.equals("POST") && ("cross-site".equals(x.getRequestHeaders().getFirst("Sec-Fetch-Site"))
                || origin != null && !("http://" + host).equalsIgnoreCase(origin))) {
            throw new Failure(403, "Запрос отклонён. Откройте приложение и повторите действие.");
        }
    }

    private static void requireCsrf(Store.Session session, String token) throws Failure {
        if (!Security.equalTokens(token, session.csrfToken())) {
            throw new Failure(403, "Обновите страницу и повторите действие.");
        }
    }

    private static byte[] read(HttpExchange x, int max, String error) throws IOException, Failure {
        String contentLength = x.getRequestHeaders().getFirst("Content-Length");
        if (contentLength != null) {
            try {
                if (Long.parseLong(contentLength) > max) throw new Failure(413, error);
            } catch (NumberFormatException invalidLength) {
                throw new Failure(400, "Некорректный размер запроса.");
            }
        }
        byte[] data = x.getRequestBody().readNBytes(max + 1);
        if (data.length > max) throw new Failure(413, error);
        return data;
    }

    private static Map<String, String> form(HttpExchange x) throws IOException, Failure {
        if (!contentType(x).equals("application/x-www-form-urlencoded")) {
            throw new Failure(415, "Отправьте данные через форму приложения.");
        }
        return decodeParameters(new String(read(x, MAX_FORM, "Форма слишком большая."), StandardCharsets.UTF_8));
    }

    private static String contentType(HttpExchange x) {
        String type = x.getRequestHeaders().getFirst("Content-Type");
        return type == null ? "" : type.split(";", 2)[0].strip().toLowerCase(Locale.ROOT);
    }

    private static Map<String, String> decodeParameters(String values) throws Failure {
        Map<String, String> result = new LinkedHashMap<>();
        if (values != null) {
            for (String pair : values.split("&")) {
                String[] parts = pair.split("=", 2);
                result.put(decode(parts[0]), parts.length == 2 ? decode(parts[1]) : "");
            }
        }
        return result;
    }

    private static String decode(String value) throws Failure {
        if (value == null) return "";
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException error) {
            throw new Failure(400, "Запрос содержит некорректную кодировку.");
        }
    }

    private static String cookie(HttpExchange x) {
        String header = x.getRequestHeaders().getFirst("Cookie");
        if (header == null) return null;
        String prefix = COOKIE + "=";
        for (String part : header.split(";")) {
            String value = part.strip();
            if (value.startsWith(prefix) && TOKEN.matcher(value.substring(prefix.length())).matches()) {
                return value.substring(prefix.length());
            }
        }
        return null;
    }

    private static void setCookie(HttpExchange x, String token, int maxAge) {
        x.getResponseHeaders().add("Set-Cookie", COOKIE + "=" + token + "; Path=/; Max-Age=" + maxAge + "; HttpOnly; SameSite=Lax");
    }

    private static void redirect(HttpExchange x, String path) throws IOException {
        x.getResponseHeaders().set("Location", path);
        x.sendResponseHeaders(303, -1);
    }

    private static void html(HttpExchange x, int status, String document) throws IOException {
        respond(x, status, "text/html; charset=utf-8", bytes(document));
    }

    private static void error(HttpExchange x, int status, String message) throws IOException {
        if (x.getRequestURI().getPath().equals("/api/files")) {
            respond(x, status, "text/plain; charset=utf-8", bytes(message));
        } else {
            html(x, status, Views.error(status, message));
        }
    }

    private static void respond(HttpExchange x, int status, String type, byte[] body) throws IOException {
        x.getResponseHeaders().set("Content-Type", type);
        if (body.length == 0) {
            x.getResponseHeaders().set("Content-Length", "0");
            x.sendResponseHeaders(status, -1);
        } else {
            x.sendResponseHeaders(status, body.length);
            x.getResponseBody().write(body);
        }
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    private static long now() {
        return Instant.now().getEpochSecond();
    }

    private static Failure missing() {
        return new Failure(404, "Эта страница или файл недоступны.");
    }

    private static Failure unavailableLink() {
        return new Failure(404, "Ссылка недействительна или закончился срок её действия.");
    }

    private static final class Failure extends Exception {
        final int status;

        Failure(int status, String message) {
            super(message);
            this.status = status;
        }
    }
}
