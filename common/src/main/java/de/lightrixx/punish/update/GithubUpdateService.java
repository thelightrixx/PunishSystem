package de.lightrixx.punish.update;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

public final class GithubUpdateService {

    private static final Set<String> ERLAUBTE_HOSTS = Set.of("api.github.com", "github.com",
            "release-assets.githubusercontent.com", "objects.githubusercontent.com");
    private static final HangarUpdateService.HttpAbruf STANDARD_ABRUF = new HangarUpdateService.HttpAbruf() {
        private final java.net.http.HttpClient client = java.net.http.HttpClient.newBuilder()
                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(20))
                .build();

        @Override
        public String leseText(String url) throws Exception {
            return new String(ladeBytes(url, 512L * 1024L), java.nio.charset.StandardCharsets.UTF_8);
        }

        @Override
        public byte[] ladeBytes(String url, long maxBytes) throws Exception {
            java.net.URI ziel = java.net.URI.create(url);
            pruefeDownloadZiel(ziel);
            long frist = System.nanoTime() + TimeUnit.MINUTES.toNanos(10);
            for (int sprung = 0; sprung <= 3; sprung++) {
                long rest = frist - System.nanoTime();
                if (rest <= 0L) {
                    throw new java.util.concurrent.TimeoutException("GitHub-Download-Zeitlimit überschritten.");
                }
                var request = java.net.http.HttpRequest.newBuilder(ziel)
                        .timeout(Duration.ofNanos(rest))
                        .header("User-Agent", "PunishSystem-Update (https://github.com/thelightrixx/PunishSystem)")
                        .GET()
                        .build();
                var response = client.send(request,
                        java.net.http.HttpResponse.BodyHandlers.ofInputStream());
                int status = response.statusCode();
                if (status >= 300 && status < 400) {
                    String zielKopf = response.headers().firstValue("Location").orElse("");
                    response.body().close();
                    if (zielKopf.isBlank()) {
                        throw new IllegalStateException("GitHub-Umleitung ohne Ziel.");
                    }
                    java.net.URI neu = ziel.resolve(zielKopf);
                    pruefeDownloadZiel(neu);
                    ziel = neu;
                    continue;
                }
                if (status < 200 || status >= 300) {
                    response.body().close();
                    throw new IllegalStateException("HTTP " + status);
                }
                byte[] body = BegrenzterDownload.lesen(response.body(), maxBytes,
                        Duration.ofNanos(frist - System.nanoTime()));
                if (body.length < 1) {
                    throw new IllegalStateException("Unerwartete GitHub-Download-Größe.");
                }
                return body;
            }
            throw new IllegalStateException("Zu viele GitHub-Umleitungen.");
        }
    };

    private GithubUpdateService() {
    }

    public static HangarUpdateService.HttpAbruf standardAbruf() {
        return STANDARD_ABRUF;
    }

    private static void pruefeDownloadZiel(java.net.URI ziel) {
        if (ziel == null || !"https".equalsIgnoreCase(ziel.getScheme())
                || ziel.getUserInfo() != null || (ziel.getPort() != -1 && ziel.getPort() != 443)
                || ziel.getHost() == null
                || ERLAUBTE_HOSTS.stream().noneMatch(host -> host.equalsIgnoreCase(ziel.getHost()))) {
            throw new IllegalArgumentException("GitHub-Download-Ziel ist nicht erlaubt.");
        }
    }

    public static HangarUpdateService.ReleaseInfo pruefe(String repository, boolean vorab,
                                                        HangarUpdateService.HttpAbruf http) throws Exception {
        Objects.requireNonNull(http, "Der HTTP-Abruf darf nicht null sein.");
        if (repository == null || !repository.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) {
            throw new IllegalArgumentException("update.github-repository muss Besitzer/Repository enthalten.");
        }
        String api = "https://api.github.com/repos/" + repository + "/releases";
        var optionen = new org.yaml.snakeyaml.LoaderOptions();
        Object roh = new org.yaml.snakeyaml.Yaml(new org.yaml.snakeyaml.constructor.SafeConstructor(optionen))
                .load(http.leseText(vorab ? api + "?per_page=30" : api + "/latest"));
        if (roh == null) {
            throw new IllegalStateException("Leere GitHub-Antwort.");
        }
        java.util.List<?> releases = roh instanceof java.util.List<?> liste ? liste : java.util.List.of(roh);
        java.util.Map<?, ?> gewaehlt = null;
        String version = "";
        for (Object kandidat : releases) {
            if (!(kandidat instanceof java.util.Map<?, ?> release)
                    || Boolean.TRUE.equals(release.get("draft"))
                    || (!vorab && Boolean.TRUE.equals(release.get("prerelease")))) {
                continue;
            }
            String tag = String.valueOf(release.get("tag_name"));
            var parsed = de.lightrixx.punish.util.PluginVersion.tryParse(tag);
            if (parsed.isEmpty() || (!vorab && parsed.get().kanalRang() < 3)) {
                continue;
            }
            String kandidatVersion = "v" + tag.replaceFirst("^[vV]", "");
            if (gewaehlt == null || UpdateVergleich.neuerVerfuegbar(version, kandidatVersion)) {
                gewaehlt = release;
                version = kandidatVersion;
            }
        }
        if (gewaehlt == null || !(gewaehlt.get("assets") instanceof java.util.List<?> assets)) {
            throw new IllegalStateException("Kein passendes GitHub Release gefunden.");
        }
        String tag = String.valueOf(gewaehlt.get("tag_name"));
        java.util.Map<String, java.util.Map<?, ?>> dateien = new java.util.LinkedHashMap<>();
        for (Object objekt : assets) {
            if (objekt instanceof java.util.Map<?, ?> asset && asset.get("name") instanceof String name) {
                if (dateien.putIfAbsent(name, asset) != null) {
                    throw new IllegalStateException("Doppeltes Release-Artefakt: " + name);
                }
            }
        }
        var summenDatei = dateien.get("SHA256SUMS.txt");
        if (summenDatei == null) {
            throw new IllegalStateException("SHA256SUMS.txt fehlt im GitHub Release.");
        }
        java.util.Map<String, String> summen = new java.util.HashMap<>();
        for (String zeile : http.leseText(githubDownloadUrl(summenDatei, repository, tag)).lines().toList()) {
            var matcher = java.util.regex.Pattern.compile("^([0-9a-fA-F]{64}) [ *](.+)$").matcher(zeile);
            if (matcher.matches() && summen.putIfAbsent(matcher.group(2), matcher.group(1)) != null) {
                throw new IllegalStateException("Doppelte Prüfsumme: " + matcher.group(2));
            }
        }
        java.util.List<HangarUpdateService.Artefakt> downloads = new java.util.ArrayList<>();
        String[] teile = version.split("\\+", 2);
        for (String variante : java.util.List.of("velocity", "bridge", "bridge-1.21")) {
            String altName = "PunishSystem-" + teile[0] + "-(" + variante + ")"
                    + (teile.length == 2 ? "+" + teile[1].replace('-', '_') : "") + ".jar";
            String name = "PunishSystem-" + version + "-" + variante + ".jar";
            if (dateien.containsKey(altName)) {
                if (dateien.containsKey(name)) {
                    throw new IllegalStateException("Zwei Release-Artefakte für " + variante + ".");
                }
                name = altName;
            }
            var asset = dateien.get(name);
            String hash = summen.get(name);
            if (asset == null || hash == null) {
                throw new IllegalStateException("Artefakt oder SHA-256 fehlt im GitHub Release: " + name);
            }
            Object digest = asset.get("digest");
            if (digest instanceof String text && !text.equalsIgnoreCase("sha256:" + hash)) {
                throw new IllegalStateException("Widersprüchliche SHA-256-Prüfsumme: " + name);
            }
            downloads.add(new HangarUpdateService.Artefakt(variante.toUpperCase(Locale.ROOT), name,
                    githubDownloadUrl(asset, repository, tag), hash));
        }
        return new HangarUpdateService.ReleaseInfo(version,
                Boolean.TRUE.equals(gewaehlt.get("prerelease")) ? "Beta" : "Release", downloads);
    }

    private static String githubDownloadUrl(java.util.Map<?, ?> asset, String repository, String tag) {
        String url = String.valueOf(asset.get("browser_download_url"));
        java.net.URI uri = java.net.URI.create(url);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !"github.com".equalsIgnoreCase(uri.getHost())
                || uri.getUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                || !("/" + repository + "/releases/download/" + tag + "/" + asset.get("name"))
                        .equals(uri.getPath())) {
            throw new IllegalArgumentException("Release-Download liegt außerhalb des gewählten GitHub Releases.");
        }
        return url;
    }

}
