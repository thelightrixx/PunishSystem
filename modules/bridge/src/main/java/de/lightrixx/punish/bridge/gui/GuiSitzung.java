package de.lightrixx.punish.bridge.gui;

import de.lightrixx.punish.model.ParseResult;
import de.lightrixx.punish.util.TimeParser;

import java.util.Arrays;
import java.util.Objects;

public final class GuiSitzung {

    public enum Aktion {
        BAN("ban", true, true, false, "punish.ban"),
        PERMABANN("permabann", false, true, false, "punish.permabann"),
        MUTE("mute", true, true, false, "punish.mute"),
        KICK("kick", false, true, false, "punish.kick"),
        TIMEOUT("timeout", true, true, false, "punish.timeout"),
        FREEZE("freeze", true, true, false, "punish.freeze"),
        WARN("warn", false, true, false, "punish.warn"),
        VERSTOSS("verstoss", false, true, false, "punish.verstoss"),
        NOTE("note", false, true, false, "punish.note"),
        UNMUTE("unmute", false, false, true, "punish.unmute"),
        PARDON("pardon", false, false, true, "punish.pardon"),
        UNTIMEOUT("untimeout", false, false, true, "punish.untimeout"),
        UNFREEZE("unfreeze", false, false, true, "punish.unfreeze");

        private final String befehl;
        private final boolean brauchtDauer;
        private final boolean brauchtGrund;
        private final boolean entstrafe;
        private final String permission;

        Aktion(String befehl, boolean brauchtDauer, boolean brauchtGrund,
               boolean entstrafe, String permission) {
            this.befehl = befehl;
            this.brauchtDauer = brauchtDauer;
            this.brauchtGrund = brauchtGrund;
            this.entstrafe = entstrafe;
            this.permission = permission;
        }

        public String befehl() {
            return befehl;
        }

        public boolean brauchtDauer() {
            return brauchtDauer;
        }

        public boolean brauchtGrund() {
            return brauchtGrund;
        }

        public boolean entstrafe() {
            return entstrafe;
        }

        public String permission() {
            return permission;
        }

        /**
         * Kick, Warn, Notiz und Verstoss kennen keinen Scope; ihre Befehle wirken
         * netzwerkweit. Die GUI darf fuer sie keine wirkungslose Auswahl anbieten.
         */
        public boolean brauchtScope() {
            return switch (this) {
                case KICK, WARN, VERSTOSS, NOTE -> false;
                default -> true;
            };
        }
    }

    public enum Schritt {
        SPIELER, AKTION, GRUND, DAUER, SCOPE, BESTAETIGEN
    }

    private static final TimeParser ZEIT = new TimeParser();
    private Integer punkte;
    private String ziel;
    private Aktion aktion;
    private String grund = "";
    private String dauer = "";
    private String stufe = "medium";
    private String scope = "--global";
    private boolean silent = false;
    private Schritt schritt = Schritt.SPIELER;
    private int seite = 1;

    public String ziel() {
        return ziel == null ? "" : ziel;
    }

    public void ziel(String ziel) {
        String neu = ziel == null ? "" : ziel.trim();
        if (!ziel().equalsIgnoreCase(neu)) {
            zuruecksetzen();
        }
        this.ziel = neu;
    }

    public Aktion aktion() {
        return aktion;
    }

    public void aktion(Aktion aktion) {
        if (this.aktion != aktion) {
            String spieler = ziel();
            zuruecksetzen();
            ziel = spieler;
        }
        this.aktion = aktion;
    }

    public String grund() {
        return grund == null ? "" : grund;
    }

    public void grund(String grund) {
        this.grund = grund == null ? "" : grund.trim();
    }

    public String dauer() {
        return dauer == null ? "" : dauer;
    }

    public void dauer(String dauer) {
        this.dauer = dauer == null ? "" : dauer.trim();
    }

    public String stufe() {
        return stufe;
    }

    public void stufe(String stufe) {
        punkte = null;
        this.stufe = stufe == null || stufe.isBlank() ? "medium" : stufe.trim().toLowerCase(java.util.Locale.ROOT);
    }

    void stufe(String stufe, Integer punkte) {
        stufe(stufe);
        this.punkte = punkte;
    }

    Integer punkte() {
        return punkte;
    }

    static boolean gueltigeDauer(Aktion aktion, String text) {
        if (aktion == null || !aktion.brauchtDauer() || text == null || text.length() > 32
                || text.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        return switch (ZEIT.parsen(text)) {
            case ParseResult.Geltzeit zeit -> true;
            case ParseResult.Permanent permanent -> aktion == Aktion.FREEZE;
            default -> false;
        };
    }

    static boolean gueltigerGrund(String text) {
        return text != null && text.length() <= 120 && !bereinigeGrund(text).isBlank()
                && text.chars().noneMatch(Character::isISOControl);
    }

    public String scope() {
        return scope == null || scope.isBlank() ? "--global" : scope;
    }

    public void scope(String scope) {
        this.scope = scope == null || scope.isBlank() ? "--global" : scope.trim();
    }

    public boolean silent() {
        return silent;
    }

    public void silent(boolean silent) {
        this.silent = silent;
    }

    public void wechselSilent() {
        this.silent = !this.silent;
    }

    public Schritt schritt() {
        return schritt;
    }

    public void schritt(Schritt schritt) {
        this.schritt = Objects.requireNonNull(schritt, "Der Schritt darf nicht null sein.");
    }

    public int seite() {
        return seite;
    }

    public void seite(int seite) {
        this.seite = Math.max(1, seite);
    }

    public void zuruecksetzen() {
        this.ziel = "";
        this.aktion = null;
        this.grund = "";
        this.dauer = "";
        this.stufe = "medium";
        this.punkte = null;
        this.scope = "--global";
        this.silent = false;
        this.schritt = Schritt.SPIELER;
        this.seite = 1;
    }

    public boolean bereitZumSenden() {
        if (!ziel().matches("[A-Za-z0-9_.]{1,16}") || aktion == null) {
            return false;
        }
        if (aktion.brauchtGrund() && !gueltigerGrund(grund())) {
            return false;
        }
        if (aktion.brauchtDauer() && !gueltigeDauer(aktion, dauer())) {
            return false;
        }
        return true;
    }

    /**
     * Entfernt trailing Scope-/Silent-Flag-Tokens aus dem Grund-Text. Das GUI-Scope-Flag wird
     * in {@link #baueZeile()} angehängt. Zusätzliche Scope-Flags im Grund würden der
     * GUI-Auswahl widersprechen und den Befehl ungültig machen. Bewusst lokal
     * umgesetzt: Der Bridge-Shade schließt `command/**` aus.
     */
    private static String bereinigeGrund(String grund) {
        if (grund == null || grund.isEmpty()) {
            return "";
        }
        String[] teile = grund.trim().split("\\s+");
        int ende = teile.length;
        while (ende > 0 && istFlagToken(teile[ende - 1])) {
            ende--;
        }
        return String.join(" ", Arrays.copyOfRange(teile, 0, ende));
    }

    private static boolean istFlagToken(String token) {
        return "-s".equals(token) || (token.startsWith("--") && token.length() >= 3);
    }

    public String baueZeile() {
        String z = ziel().trim();
        String g = bereinigeGrund(grund().trim());
        String d = dauer().trim();
        String s = scope();
        if (!bereitZumSenden()) {
            return "";
        }
        String basis = switch (aktion) {
            case BAN -> "ban " + z + " " + d + " " + g + " " + s;
            case PERMABANN -> "permabann " + z + " " + g + " " + s;
            case MUTE -> "mute " + z + " " + d + " " + g + " " + s;
            case KICK -> "kick " + z + " " + g;
            case TIMEOUT -> "timeout " + z + " " + d + " " + g + " " + s;
            case FREEZE -> "freeze " + z + " " + d + " " + g + " " + s;
            case WARN -> "warn add " + z + " " + g;
            case VERSTOSS -> "verstoss add " + z + " " + g + " level=" + stufe();
            case NOTE -> "punish-note add " + z + " " + g;
            case UNMUTE -> "unmute " + z + " " + s;
            case PARDON -> "pardon " + z + " " + s;
            case UNTIMEOUT -> "untimeout " + z + " " + s;
            case UNFREEZE -> "unfreeze " + z + " " + s;
        };
        return silent ? basis + " -s" : basis;
    }

    public String vorschau() {
        String zeile = baueZeile();
        return zeile.isEmpty() ? "/" : "/" + zeile;
    }
}
