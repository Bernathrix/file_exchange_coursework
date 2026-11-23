package ru.coursework.files;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

final class Views {
    private static final Locale RU = Locale.forLanguageTag("ru");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm", RU)
            .withZone(ZoneId.systemDefault());
    private static final double MIB = 1024.0 * 1024;

    private Views() {}

    static String account(boolean register, String login, String error) {
        String title = register ? "Создать аккаунт" : "Войти в Папку";
        String route = register ? "/register" : "/login";
        String submit = register ? "Зарегистрироваться" : "Войти";
        String alternate = register
                ? "Уже есть аккаунт? <a href=\"/login\">Войти</a>"
                : "Впервые здесь? <a href=\"/register\">Зарегистрироваться</a>";
        return page(title, """
                <main class="auth">
                  <section class="auth-hero">
                    %s
                    <div class="auth-pitch">
                      <p class="auth-heading">Файлы под рукой.<br>Доступ по ссылке.</p>
                      <p>Загружайте документы и выбирайте, сколько времени их можно скачивать.</p>
                    </div>
                    <div class="folder-art" aria-hidden="true"><span></span><span></span><span></span></div>
                  </section>
                  <section class="auth-form" aria-labelledby="account-title">
                    <h1 id="account-title">%s</h1>
                    %s
                    <form action="%s" method="post">
                      <label for="login">Логин</label>
                      <input id="login" name="login" value="%s" autocomplete="username" spellcheck="false"
                        autocapitalize="none" minlength="3" maxlength="24" required autofocus aria-describedby="login-help">
                      <small id="login-help">3–24 символа. Латиница, цифры, точка, дефис или подчёркивание.
                        Начните с буквы или цифры.</small>
                      <label for="password">Пароль</label>
                      <input type="password" id="password" name="password" autocomplete="%s"
                        minlength="8" maxlength="128" required aria-describedby="password-help">
                      <small id="password-help">От 8 до 128 символов.</small>
                      <button class="button primary full" type="submit">%s</button>
                    </form>
                    <p class="account-alternate">%s</p>
                  </section>
                </main>
                """.formatted(brand("/"), title, error == null ? "" : message(error, true), route, escape(login),
                register ? "new-password" : "current-password", submit, alternate), "");
    }

    static String files(Store.Session session, List<Store.FileInfo> all, String search, String notice) {
        long used = all.stream().mapToLong(Store.FileInfo::size).sum();
        String needle = search.toLowerCase(Locale.ROOT);
        List<Store.FileInfo> shown = all.stream()
                .filter(file -> file.name().toLowerCase(Locale.ROOT).contains(needle)).toList();
        String alert = switch (notice == null ? "" : notice) {
            case "uploaded" -> message("Файл загружен.", false);
            case "removed" -> message("Файл и его ссылки удалены.", false);
            default -> "";
        };

        String listing;
        if (shown.isEmpty()) {
            boolean empty = search.isEmpty();
            listing = emptyPanel(empty ? "Файлов пока нет" : "Ничего не найдено",
                    empty ? "Первый файл появится здесь после загрузки." : "Попробуйте изменить запрос.",
                    empty ? "" : "<a href=\"/files\">Показать все файлы</a>");
        } else {
            StringBuilder rows = new StringBuilder();
            for (Store.FileInfo file : shown) rows.append(fileRow(file, session.csrfToken()));
            listing = """
                    <div class="table-card">
                      <table><thead><tr><th scope="col">Имя</th><th scope="col">Размер</th>
                        <th scope="col" class="extra-column">Добавлен</th><th scope="col" class="actions">Действия</th></tr></thead>
                        <tbody>%s</tbody>
                      </table>
                    </div>
                    """.formatted(rows);
        }
        return workspace(session, "files", used, "Мои файлы", """
                <div class="page-heading">
                  <h1>Мои файлы</h1>
                  <p>Храните файлы в личном кабинете и открывайте доступ по ссылке.</p>
                </div>
                %s
                <section class="dropzone" id="dropzone" aria-labelledby="drop-title">
                  <div class="upload-mark" aria-hidden="true">↑</div>
                  <div class="drop-copy">
                    <h2 id="drop-title">Перетащите файл сюда</h2>
                    <p>До 16 МиБ за одну загрузку</p>
                  </div>
                  <label for="file-picker" class="button primary">Выбрать файл</label>
                  <input id="file-picker" type="file" class="visually-hidden">
                </section>
                <p class="upload-status" id="upload-status" role="status" hidden></p>
                <section aria-labelledby="file-list">
                  <div class="section-bar">
                    <div><h2 id="file-list">Все файлы</h2><p class="section-count">%s</p></div>
                    <form class="search" method="get" action="/files" role="search">
                      <label class="visually-hidden" for="file-search">Поиск по имени</label>
                      <input id="file-search" name="q" type="search" value="%s" maxlength="100" placeholder="Поиск по имени">
                      <button class="button quiet" type="submit">Найти</button>
                    </form>
                  </div>
                  %s
                </section>
                """.formatted(alert, count(shown.size(), "файл", "файла", "файлов"), escape(search), listing));
    }

    static String links(Store.Session session, List<Store.Link> links, long now, long used, String notice) {
        boolean justCreated = "created".equals(notice);
        String alert = justCreated ? message("Ссылка создана. Скопируйте её или откройте страницу скачивания.", false)
                : "revoked".equals(notice) ? message("Ссылка отключена.", false) : "";
        String listing;
        if (links.isEmpty()) {
            listing = emptyPanel("Ссылок пока нет", "Откройте меню файла и выберите «Создать ссылку».",
                    "<a class=\"button primary\" href=\"/files\">К моим файлам</a>");
        } else {
            var rows = new StringBuilder();
            for (Store.Link link : links) rows.append(linkRow(link, now, session.csrfToken()));
            listing = """
                    <div class="table-card"><table>
                      <thead><tr><th scope="col">Файл</th><th scope="col">Действует до</th>
                        <th scope="col" class="extra-column">Статус</th><th scope="col" class="actions">Действия</th></tr></thead>
                      <tbody>%s</tbody>
                    </table></div>
                    """.formatted(rows);
        }
        long active = links.stream().filter(link -> link.expiresAt() > now).count();
        return workspace(session, "links", used, "Ссылки", """
                <div class="page-heading">
                  <h1>Ссылки</h1>
                  <p>Любой, у кого есть действующая ссылка, может скачать указанный файл.</p>
                </div>
                %s
                <div class="section-bar">
                  <div><h2>Ссылки на файлы</h2><p class="section-count">%s</p></div>
                </div>
                %s
                <p id="copy-status" class="upload-status" role="status" hidden></p>
                """.formatted(alert, count(active, "активная ссылка", "активные ссылки", "активных ссылок"), listing));
    }

    static String publicLink(Store.Link link) {
        return page("Скачать файл", """
                <main class="standalone">
                  %s
                  <section class="standalone-card">
                    %s
                    <h1>%s</h1>
                    <p>%s · доступ до %s</p>
                    <a class="button primary" href="/s/%s/download">Скачать файл</a>
                  </section>
                </main>
                """.formatted(brand("/"), fileIcon(link.name()), escape(link.name()), size(link.size()),
                DATE.format(Instant.ofEpochSecond(link.expiresAt())), link.token()), "");
    }

    static String error(int status, String message) {
        return page("Страница недоступна", """
                <main class="standalone">
                  %s
                  <section class="standalone-card">
                    <p class="error-code">%d</p>
                    <h1>Операция недоступна</h1>
                    <p>%s</p>
                    <a class="button quiet" href="/">На главную</a>
                  </section>
                </main>
                """.formatted(brand("/"), status, escape(message)), "");
    }

    private static String workspace(Store.Session session, String section, long used, String title, String content) {
        return page(title, """
                <div class="workspace">
                  <aside class="sidebar">
                    %s
                    <nav aria-label="Папка">
                      <a href="/files"%s><span aria-hidden="true">▤</span>Мои файлы</a>
                      <a href="/links"%s><span aria-hidden="true">↗</span>Ссылки</a>
                    </nav>
                    <div class="sidebar-bottom">
                      <div class="storage">
                        <label for="usage">Хранилище</label>
                        <progress id="usage" value="%d" max="%d"></progress>
                        <p>%s из 100 МиБ</p>
                      </div>
                      <div class="profile">
                        <span class="avatar" aria-hidden="true">%s</span>
                        <strong>%s</strong>
                        <form method="post" action="/logout">
                          %s
                          <button type="submit" class="signout" aria-label="Выйти" title="Выйти">↪</button>
                        </form>
                      </div>
                    </div>
                  </aside>
                  <main class="main">%s</main>
                </div>
                """.formatted(brand("/files"), current(section.equals("files")), current(section.equals("links")),
                used, Controller.USER_QUOTA, size(used),
                escape(session.login().substring(0, 1).toUpperCase(Locale.ROOT)), escape(session.login()),
                csrf(session.csrfToken()), content), session.csrfToken());
    }

    private static String fileRow(Store.FileInfo file, String token) {
        return """
                <tr>
                  <td><div class="file-name">%s<span title="%s">%s</span></div></td>
                  <td class="nowrap">%s</td>
                  <td class="extra-column nowrap">%s</td>
                  <td class="actions">
                    <div class="action-group">
                      <a class="button quiet compact" href="/files/%s/download">Скачать</a>
                      <details class="menu">
                        <summary class="button quiet compact" aria-label="Действия с файлом" title="Действия с файлом">⋯</summary>
                        <div class="menu-panel">
                          <form method="post" action="/files/%s/share" class="create-link">
                            %s
                            <label>Срок действия
                              <select name="hours"><option value="1">1 час</option><option value="24" selected>1 день</option>
                                <option value="168">7 дней</option></select>
                            </label>
                            <button class="button primary full" type="submit">Создать ссылку</button>
                          </form>
                          <form method="post" action="/files/%s/remove" data-confirm="Удалить файл и отключить все его ссылки?">
                            %s
                            <button class="button danger full" type="submit">Удалить файл</button>
                          </form>
                        </div>
                      </details>
                    </div>
                  </td>
                </tr>
                """.formatted(fileIcon(file.name()), escape(file.name()), escape(file.name()), size(file.size()),
                DATE.format(Instant.ofEpochSecond(file.createdAt())), file.id(), file.id(), csrf(token), file.id(), csrf(token));
    }

    private static String linkRow(Store.Link link, long now, String csrfToken) {
        boolean active = link.expiresAt() > now;
        String url = "/s/" + link.token();
        String buttons = active
                ? "<a class=\"button quiet compact\" href=\"" + url + "\">Открыть</a>"
                  + "<button class=\"button quiet compact\" type=\"button\" data-copy=\"" + url + "\">Копировать</button>"
                : "";
        return """
                <tr>
                  <td><div class="file-name">%s<span title="%s">%s</span></div></td>
                  <td class="nowrap">%s</td>
                  <td class="extra-column"><span class="state %s">%s</span></td>
                  <td class="actions"><div class="action-group">
                    %s
                    <form method="post" action="/links/%s/revoke" data-confirm="Отключить доступ по этой ссылке?">
                      %s
                      <button class="button danger compact" type="submit">%s</button>
                    </form>
                  </div></td>
                </tr>
                """.formatted(fileIcon(link.name()), escape(link.name()), escape(link.name()),
                DATE.format(Instant.ofEpochSecond(link.expiresAt())), active ? "active" : "",
                active ? "Действует" : "Истекла", buttons, link.token(), csrf(csrfToken), active ? "Отключить" : "Убрать");
    }

    private static String fileIcon(String name) {
        int dot = name.lastIndexOf('.');
        String extension = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        String theme = switch (extension) {
            case "jpg", "jpeg", "png", "gif", "webp" -> "image";
            case "zip", "rar", "7z", "tar", "gz" -> "archive";
            case "pdf", "doc", "docx", "txt" -> "document";
            default -> "generic";
        };
        String label = extension.matches("[a-z0-9]{1,4}") ? extension.toUpperCase(Locale.ROOT) : "ФАЙЛ";
        return "<span class=\"file-icon " + theme + "\" aria-hidden=\"true\">" + label + "</span>";
    }

    private static String emptyPanel(String title, String text, String action) {
        return """
                <div class="empty">
                  <span class="empty-icon" aria-hidden="true">▤</span>
                  <h3>%s</h3><p>%s</p>%s
                </div>
                """.formatted(title, text, action);
    }

    private static String message(String text, boolean error) {
        return "<p class=\"message" + (error ? " problem" : "") + "\" role=\""
                + (error ? "alert" : "status") + "\">" + escape(text) + "</p>";
    }

    private static String brand(String href) {
        return """
                <a class="brand" href="%s"><span class="brand-mark" aria-hidden="true"></span><span>Папка</span></a>
                """.formatted(href);
    }

    private static String current(boolean active) {
        return active ? " aria-current=\"page\"" : "";
    }

    private static String csrf(String token) {
        return "<input type=\"hidden\" name=\"csrf\" value=\"" + escape(token) + "\">";
    }

    private static String count(long number, String one, String few, String many) {
        long lastTwo = number % 100;
        long last = number % 10;
        String word = lastTwo >= 11 && lastTwo <= 14 ? many : last == 1 ? one : last >= 2 && last <= 4 ? few : many;
        return number + " " + word;
    }

    private static String size(long size) {
        if (size >= MIB) return String.format(RU, "%.1f МиБ", size / MIB);
        if (size >= 1024) return String.format(RU, "%.1f КиБ", size / 1024.0);
        return size + " Б";
    }

    private static String page(String title, String body, String token) {
        return """
                <!doctype html>
                <html lang="ru"><head>
                  <meta charset="utf-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1">
                  <meta name="csrf-token" content="%s">
                  <title>%s · Папка</title>
                  <link rel="stylesheet" href="/assets/styles.css">
                  <script defer src="/assets/app.js"></script>
                </head><body>%s</body></html>
                """.formatted(escape(token), escape(title), body);
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
}
