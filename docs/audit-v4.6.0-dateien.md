# Dateiinventar des Audits v4.6.0

Bezug: [Auditbericht, Befunde und Prüfgrenzen](audit-v4.6.0.md). Stand der lokalen Prüfung: 05.12.2026.

Die folgenden Tabellen trennen Inhaltsprüfung, Testausführung und Serverlaufzeit. Eine bestandene Modulsuite bedeutet keine vollständige Pfadabdeckung jeder Datei. Die Laufzeitprüfungen mit echten Datenbanken, Sockets und nativen ONNX-Testmodellen sind im Hauptbericht aufgeführt. Ein echter Minecraft-Serverlauf wurde für keine Datei durchgeführt.

## Produktionsquellen

Alle 227 Produktionsquelldateien wurden inhaltlich gelesen oder für gemeinsame Muster vollständig mit dem gelesenen Gegenstück verglichen. Dazu gehören die unmodifizierten kleinen Modelle, Hilfen und Integrationen. Die gemeinsamen Repositorymuster sowie API-Varianten wurden zusätzlich querverglichen. Generierte Dateien unter target sind hier ausdrücklich ausgenommen.

| Modul | Anzahl Quelldateien | Modultest | Echter Minecraft-Serverlauf |
| --- | ---: | --- | --- |
| common | 160 | bestanden; Einschränkungen im Hauptbericht | nicht durchgeführt |
| velocity | 29 | bestanden; Einschränkungen im Hauptbericht | nicht durchgeführt |
| bridge | 36 | bestanden; Einschränkungen im Hauptbericht | nicht durchgeführt |
| bridge-1.21 | 2 | bestanden; Einschränkungen im Hauptbericht | nicht durchgeführt |

### common

| Datei | Inhaltsprüfung |
| --- | --- |
| [common/src/main/java/de/lightrixx/punish/chatfilter/BertWordPieceTokenizer.java](../common/src/main/java/de/lightrixx/punish/chatfilter/BertWordPieceTokenizer.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/ChatfilterAusfall.java](../common/src/main/java/de/lightrixx/punish/chatfilter/ChatfilterAusfall.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/FilterKanal.java](../common/src/main/java/de/lightrixx/punish/chatfilter/FilterKanal.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/FilterTreffer.java](../common/src/main/java/de/lightrixx/punish/chatfilter/FilterTreffer.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/TextHash.java](../common/src/main/java/de/lightrixx/punish/chatfilter/TextHash.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/TextNormalisierer.java](../common/src/main/java/de/lightrixx/punish/chatfilter/TextNormalisierer.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/ToxizitaetsModell.java](../common/src/main/java/de/lightrixx/punish/chatfilter/ToxizitaetsModell.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/TrefferQuelle.java](../common/src/main/java/de/lightrixx/punish/chatfilter/TrefferQuelle.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/chatfilter/WortlistenFilter.java](../common/src/main/java/de/lightrixx/punish/chatfilter/WortlistenFilter.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/AltsCommand.java](../common/src/main/java/de/lightrixx/punish/command/AltsCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/BanAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/BanAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/BanCommand.java](../common/src/main/java/de/lightrixx/punish/command/BanCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/BanIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/BanIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/DeleteIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/DeleteIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/FreezeCommand.java](../common/src/main/java/de/lightrixx/punish/command/FreezeCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/KickAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/KickAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/KickCommand.java](../common/src/main/java/de/lightrixx/punish/command/KickCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/KickIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/KickIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/MuteAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/MuteAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/MuteCommand.java](../common/src/main/java/de/lightrixx/punish/command/MuteCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/MuteIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/MuteIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PardonAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/PardonAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PardonCommand.java](../common/src/main/java/de/lightrixx/punish/command/PardonCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PermabannCommand.java](../common/src/main/java/de/lightrixx/punish/command/PermabannCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PsCheckCommand.java](../common/src/main/java/de/lightrixx/punish/command/PsCheckCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishDiagnosticsCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishDiagnosticsCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishEditCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishEditCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishEditEingaben.java](../common/src/main/java/de/lightrixx/punish/command/PunishEditEingaben.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishExportCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishExportCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishHelpCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishHelpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishHistoryCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishHistoryCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishmentsFilter.java](../common/src/main/java/de/lightrixx/punish/command/PunishmentsFilter.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishmentsQuery.java](../common/src/main/java/de/lightrixx/punish/command/PunishmentsQuery.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishmentsQueryParser.java](../common/src/main/java/de/lightrixx/punish/command/PunishmentsQueryParser.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishNoteCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishNoteCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishStatsCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishStatsCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishStatusCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishStatusCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishUndoCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishUndoCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishVersionCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishVersionCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/PunishVorlageCommand.java](../common/src/main/java/de/lightrixx/punish/command/PunishVorlageCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/ReportCommand.java](../common/src/main/java/de/lightrixx/punish/command/ReportCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/ReportsCommand.java](../common/src/main/java/de/lightrixx/punish/command/ReportsCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/RuecknahmeSender.java](../common/src/main/java/de/lightrixx/punish/command/RuecknahmeSender.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/ScopeParser.java](../common/src/main/java/de/lightrixx/punish/command/ScopeParser.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/TimeoutAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/TimeoutAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/TimeoutCommand.java](../common/src/main/java/de/lightrixx/punish/command/TimeoutCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/TimeoutIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/TimeoutIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UnbanIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/UnbanIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UnfreezeCommand.java](../common/src/main/java/de/lightrixx/punish/command/UnfreezeCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UnmuteAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/UnmuteAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UnmuteCommand.java](../common/src/main/java/de/lightrixx/punish/command/UnmuteCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UnmuteIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/UnmuteIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UntimeoutAllCommand.java](../common/src/main/java/de/lightrixx/punish/command/UntimeoutAllCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UntimeoutCommand.java](../common/src/main/java/de/lightrixx/punish/command/UntimeoutCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/UntimeoutIpCommand.java](../common/src/main/java/de/lightrixx/punish/command/UntimeoutIpCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/VerstossCommand.java](../common/src/main/java/de/lightrixx/punish/command/VerstossCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/command/WarnCommand.java](../common/src/main/java/de/lightrixx/punish/command/WarnCommand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/AuftragsPlaner.java](../common/src/main/java/de/lightrixx/punish/core/AuftragsPlaner.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/BefehlsSender.java](../common/src/main/java/de/lightrixx/punish/core/BefehlsSender.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/GeplanteAufgabe.java](../common/src/main/java/de/lightrixx/punish/core/GeplanteAufgabe.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/Konfiguration.java](../common/src/main/java/de/lightrixx/punish/core/Konfiguration.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/MessageKeys.java](../common/src/main/java/de/lightrixx/punish/core/MessageKeys.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/OfflineVerzeichnis.java](../common/src/main/java/de/lightrixx/punish/core/OfflineVerzeichnis.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/OnlineSpieler.java](../common/src/main/java/de/lightrixx/punish/core/OnlineSpieler.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/Permissions.java](../common/src/main/java/de/lightrixx/punish/core/Permissions.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/RangBuendel.java](../common/src/main/java/de/lightrixx/punish/core/RangBuendel.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/core/SpielerVerzeichnis.java](../common/src/main/java/de/lightrixx/punish/core/SpielerVerzeichnis.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/hook/LuckPermsZugang.java](../common/src/main/java/de/lightrixx/punish/hook/LuckPermsZugang.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/BanRecord.java](../common/src/main/java/de/lightrixx/punish/model/BanRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/CachedPlayer.java](../common/src/main/java/de/lightrixx/punish/model/CachedPlayer.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/FreezeRecord.java](../common/src/main/java/de/lightrixx/punish/model/FreezeRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/HistoryEntry.java](../common/src/main/java/de/lightrixx/punish/model/HistoryEntry.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/HistoryEreignis.java](../common/src/main/java/de/lightrixx/punish/model/HistoryEreignis.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/HistoryType.java](../common/src/main/java/de/lightrixx/punish/model/HistoryType.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/IpBanRecord.java](../common/src/main/java/de/lightrixx/punish/model/IpBanRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/IpMuteRecord.java](../common/src/main/java/de/lightrixx/punish/model/IpMuteRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/IpStrafSchluessel.java](../common/src/main/java/de/lightrixx/punish/model/IpStrafSchluessel.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/IpTimeoutRecord.java](../common/src/main/java/de/lightrixx/punish/model/IpTimeoutRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/MuteRecord.java](../common/src/main/java/de/lightrixx/punish/model/MuteRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/NoteRecord.java](../common/src/main/java/de/lightrixx/punish/model/NoteRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/ParseResult.java](../common/src/main/java/de/lightrixx/punish/model/ParseResult.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/ReportRecord.java](../common/src/main/java/de/lightrixx/punish/model/ReportRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/ReportStatus.java](../common/src/main/java/de/lightrixx/punish/model/ReportStatus.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/ServerScope.java](../common/src/main/java/de/lightrixx/punish/model/ServerScope.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/StrafSchluessel.java](../common/src/main/java/de/lightrixx/punish/model/StrafSchluessel.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/TimeoutRecord.java](../common/src/main/java/de/lightrixx/punish/model/TimeoutRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/VerpassteNachricht.java](../common/src/main/java/de/lightrixx/punish/model/VerpassteNachricht.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/VerstossKennung.java](../common/src/main/java/de/lightrixx/punish/model/VerstossKennung.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/VerstossRecord.java](../common/src/main/java/de/lightrixx/punish/model/VerstossRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/VerstossStufe.java](../common/src/main/java/de/lightrixx/punish/model/VerstossStufe.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/model/WarnRecord.java](../common/src/main/java/de/lightrixx/punish/model/WarnRecord.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/DirektClient.java](../common/src/main/java/de/lightrixx/punish/net/DirektClient.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/DirektServer.java](../common/src/main/java/de/lightrixx/punish/net/DirektServer.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/DirektVerbindung.java](../common/src/main/java/de/lightrixx/punish/net/DirektVerbindung.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/GuiProtokoll.java](../common/src/main/java/de/lightrixx/punish/net/GuiProtokoll.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/Protokoll.java](../common/src/main/java/de/lightrixx/punish/net/Protokoll.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/TransferProtokoll.java](../common/src/main/java/de/lightrixx/punish/net/TransferProtokoll.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/TunnelSignatur.java](../common/src/main/java/de/lightrixx/punish/net/TunnelSignatur.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/net/TunnelSitzung.java](../common/src/main/java/de/lightrixx/punish/net/TunnelSitzung.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/AutoBannService.java](../common/src/main/java/de/lightrixx/punish/service/AutoBannService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/BanKickHelper.java](../common/src/main/java/de/lightrixx/punish/service/BanKickHelper.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/BanService.java](../common/src/main/java/de/lightrixx/punish/service/BanService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/BroadcastService.java](../common/src/main/java/de/lightrixx/punish/service/BroadcastService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/ChatAbstand.java](../common/src/main/java/de/lightrixx/punish/service/ChatAbstand.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/FreezeService.java](../common/src/main/java/de/lightrixx/punish/service/FreezeService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/HistoryService.java](../common/src/main/java/de/lightrixx/punish/service/HistoryService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/IpBanService.java](../common/src/main/java/de/lightrixx/punish/service/IpBanService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/IpMuteService.java](../common/src/main/java/de/lightrixx/punish/service/IpMuteService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/IpSchutzHelper.java](../common/src/main/java/de/lightrixx/punish/service/IpSchutzHelper.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/IpTimeoutService.java](../common/src/main/java/de/lightrixx/punish/service/IpTimeoutService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/KickService.java](../common/src/main/java/de/lightrixx/punish/service/KickService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/Limits.java](../common/src/main/java/de/lightrixx/punish/service/Limits.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/MassenErgebnis.java](../common/src/main/java/de/lightrixx/punish/service/MassenErgebnis.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/MessageService.java](../common/src/main/java/de/lightrixx/punish/service/MessageService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/MuteService.java](../common/src/main/java/de/lightrixx/punish/service/MuteService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/NoteService.java](../common/src/main/java/de/lightrixx/punish/service/NoteService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/ProtectionService.java](../common/src/main/java/de/lightrixx/punish/service/ProtectionService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/ReportService.java](../common/src/main/java/de/lightrixx/punish/service/ReportService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/ScreenTexte.java](../common/src/main/java/de/lightrixx/punish/service/ScreenTexte.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/TimeoutService.java](../common/src/main/java/de/lightrixx/punish/service/TimeoutService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/VerstossService.java](../common/src/main/java/de/lightrixx/punish/service/VerstossService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/service/WarnService.java](../common/src/main/java/de/lightrixx/punish/service/WarnService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/BanRepository.java](../common/src/main/java/de/lightrixx/punish/storage/BanRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/DateiSicherung.java](../common/src/main/java/de/lightrixx/punish/storage/DateiSicherung.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/FreezeRepository.java](../common/src/main/java/de/lightrixx/punish/storage/FreezeRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/HistoryRepository.java](../common/src/main/java/de/lightrixx/punish/storage/HistoryRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/IoExecutor.java](../common/src/main/java/de/lightrixx/punish/storage/IoExecutor.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/IpBanRepository.java](../common/src/main/java/de/lightrixx/punish/storage/IpBanRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/IpMuteRepository.java](../common/src/main/java/de/lightrixx/punish/storage/IpMuteRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/IpTimeoutRepository.java](../common/src/main/java/de/lightrixx/punish/storage/IpTimeoutRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/Karten.java](../common/src/main/java/de/lightrixx/punish/storage/Karten.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/LogWriter.java](../common/src/main/java/de/lightrixx/punish/storage/LogWriter.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/MuteRepository.java](../common/src/main/java/de/lightrixx/punish/storage/MuteRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/mysql/MysqlKonfiguration.java](../common/src/main/java/de/lightrixx/punish/storage/mysql/MysqlKonfiguration.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/mysql/MysqlSchema.java](../common/src/main/java/de/lightrixx/punish/storage/mysql/MysqlSchema.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/mysql/MysqlVerbindung.java](../common/src/main/java/de/lightrixx/punish/storage/mysql/MysqlVerbindung.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/mysql/SpeicherTyp.java](../common/src/main/java/de/lightrixx/punish/storage/mysql/SpeicherTyp.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/mysql/YamlNachMysqlMigrator.java](../common/src/main/java/de/lightrixx/punish/storage/mysql/YamlNachMysqlMigrator.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/NoteRepository.java](../common/src/main/java/de/lightrixx/punish/storage/NoteRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/PlayerCache.java](../common/src/main/java/de/lightrixx/punish/storage/PlayerCache.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/ReportRepository.java](../common/src/main/java/de/lightrixx/punish/storage/ReportRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/SpeicherTransaktion.java](../common/src/main/java/de/lightrixx/punish/storage/SpeicherTransaktion.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/StoreLock.java](../common/src/main/java/de/lightrixx/punish/storage/StoreLock.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/TimeoutRepository.java](../common/src/main/java/de/lightrixx/punish/storage/TimeoutRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/VerpassteBroadcastsRepository.java](../common/src/main/java/de/lightrixx/punish/storage/VerpassteBroadcastsRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/VerstossRepository.java](../common/src/main/java/de/lightrixx/punish/storage/VerstossRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/WarnRepository.java](../common/src/main/java/de/lightrixx/punish/storage/WarnRepository.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/storage/YamlSpeicher.java](../common/src/main/java/de/lightrixx/punish/storage/YamlSpeicher.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/update/BegrenzterDownload.java](../common/src/main/java/de/lightrixx/punish/update/BegrenzterDownload.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/update/GithubUpdateService.java](../common/src/main/java/de/lightrixx/punish/update/GithubUpdateService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/update/HangarUpdateService.java](../common/src/main/java/de/lightrixx/punish/update/HangarUpdateService.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/update/UpdateVergleich.java](../common/src/main/java/de/lightrixx/punish/update/UpdateVergleich.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/BuildNumber.java](../common/src/main/java/de/lightrixx/punish/util/BuildNumber.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/MiniMessageUtil.java](../common/src/main/java/de/lightrixx/punish/util/MiniMessageUtil.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/PluginVersion.java](../common/src/main/java/de/lightrixx/punish/util/PluginVersion.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/StartBanner.java](../common/src/main/java/de/lightrixx/punish/util/StartBanner.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/TabHinweis.java](../common/src/main/java/de/lightrixx/punish/util/TabHinweis.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/TimeParser.java](../common/src/main/java/de/lightrixx/punish/util/TimeParser.java) | gelesen / gemeinsame Muster verglichen |
| [common/src/main/java/de/lightrixx/punish/util/ZeitFormat.java](../common/src/main/java/de/lightrixx/punish/util/ZeitFormat.java) | gelesen / gemeinsame Muster verglichen |

### velocity

| Datei | Inhaltsprüfung |
| --- | --- |
| [velocity/src/main/java/de/lightrixx/punish/velocity/BrueckenKanal.java](../velocity/src/main/java/de/lightrixx/punish/velocity/BrueckenKanal.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/ChatfilterBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/ChatfilterBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/ChatfilterStaffelService.java](../velocity/src/main/java/de/lightrixx/punish/velocity/ChatfilterStaffelService.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/DiscordBenachrichtigung.java](../velocity/src/main/java/de/lightrixx/punish/velocity/DiscordBenachrichtigung.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/GuiBrueckenDienst.java](../velocity/src/main/java/de/lightrixx/punish/velocity/GuiBrueckenDienst.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/KonfigurationsDateien.java](../velocity/src/main/java/de/lightrixx/punish/velocity/KonfigurationsDateien.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/LuckPermsKontextRechner.java](../velocity/src/main/java/de/lightrixx/punish/velocity/LuckPermsKontextRechner.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/ModellVerteilung.java](../velocity/src/main/java/de/lightrixx/punish/velocity/ModellVerteilung.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/ModerationsBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/ModerationsBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/ModerationsDienst.java](../velocity/src/main/java/de/lightrixx/punish/velocity/ModerationsDienst.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/ModerationsSpeicher.java](../velocity/src/main/java/de/lightrixx/punish/velocity/ModerationsSpeicher.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/PlatzhalterDienst.java](../velocity/src/main/java/de/lightrixx/punish/velocity/PlatzhalterDienst.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/PunishVelocity.java](../velocity/src/main/java/de/lightrixx/punish/velocity/PunishVelocity.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/SnakeYamlSpeicher.java](../velocity/src/main/java/de/lightrixx/punish/velocity/SnakeYamlSpeicher.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/Strafkatalog.java](../velocity/src/main/java/de/lightrixx/punish/velocity/Strafkatalog.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/StrafkatalogBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/StrafkatalogBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/StrafListener.java](../velocity/src/main/java/de/lightrixx/punish/velocity/StrafListener.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/TextVerteilung.java](../velocity/src/main/java/de/lightrixx/punish/velocity/TextVerteilung.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/UpdateVerteilung.java](../velocity/src/main/java/de/lightrixx/punish/velocity/UpdateVerteilung.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityAuftragsPlaner.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityAuftragsPlaner.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityBefehle.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityBefehle.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityKonfiguration.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityKonfiguration.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityReloadBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityReloadBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocitySender.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocitySender.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocitySetupBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocitySetupBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityUpdateBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityUpdateBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityVerzeichnis.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityVerzeichnis.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VelocityVpnBefehl.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VelocityVpnBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [velocity/src/main/java/de/lightrixx/punish/velocity/VpnBlocklistenDienst.java](../velocity/src/main/java/de/lightrixx/punish/velocity/VpnBlocklistenDienst.java) | gelesen / gemeinsame Muster verglichen |

### bridge

| Datei | Inhaltsprüfung |
| --- | --- |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BanCache.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BanCache.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeBefehlWeiterleitung.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeBefehlWeiterleitung.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeBrigadierBefehle.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeBrigadierBefehle.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeDateien.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeDateien.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeDiagnosticsBefehl.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeDiagnosticsBefehl.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeEnforcementListener.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeEnforcementListener.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeKonfiguration.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeKonfiguration.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/BridgeUpdater.java](../bridge/src/main/java/de/lightrixx/punish/bridge/BridgeUpdater.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterKonfiguration.java](../bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterKonfiguration.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterService.java](../bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterService.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/ModellEmpfaenger.java](../bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/ModellEmpfaenger.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/OnnxToxicityService.java](../bridge/src/main/java/de/lightrixx/punish/bridge/chatfilter/OnnxToxicityService.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/FreezeCache.java](../bridge/src/main/java/de/lightrixx/punish/bridge/FreezeCache.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiDatenDienst.java](../bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiDatenDienst.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiListener.java](../bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiListener.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiManager.java](../bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiManager.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiMenues.java](../bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiMenues.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiSitzung.java](../bridge/src/main/java/de/lightrixx/punish/bridge/gui/GuiSitzung.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/gui/PunishGuiCommand.java](../bridge/src/main/java/de/lightrixx/punish/bridge/gui/PunishGuiCommand.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/IpMuteCache.java](../bridge/src/main/java/de/lightrixx/punish/bridge/IpMuteCache.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/JarEmpfaenger.java](../bridge/src/main/java/de/lightrixx/punish/bridge/JarEmpfaenger.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/KanalClient.java](../bridge/src/main/java/de/lightrixx/punish/bridge/KanalClient.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/MuteCache.java](../bridge/src/main/java/de/lightrixx/punish/bridge/MuteCache.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/papi/PlatzhalterCache.java](../bridge/src/main/java/de/lightrixx/punish/bridge/papi/PlatzhalterCache.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/papi/PunishExpansion.java](../bridge/src/main/java/de/lightrixx/punish/bridge/papi/PunishExpansion.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/PunishBridge.java](../bridge/src/main/java/de/lightrixx/punish/bridge/PunishBridge.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/ReportWeiterleitung.java](../bridge/src/main/java/de/lightrixx/punish/bridge/ReportWeiterleitung.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/TextEmpfaenger.java](../bridge/src/main/java/de/lightrixx/punish/bridge/TextEmpfaenger.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/TimeoutCache.java](../bridge/src/main/java/de/lightrixx/punish/bridge/TimeoutCache.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/TunnelAuthBremse.java](../bridge/src/main/java/de/lightrixx/punish/bridge/TunnelAuthBremse.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/bridge/TunnelVorschlag.java](../bridge/src/main/java/de/lightrixx/punish/bridge/TunnelVorschlag.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/command/BukkitSpielerVerzeichnis.java](../bridge/src/main/java/de/lightrixx/punish/command/BukkitSpielerVerzeichnis.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/core/BukkitAuftragsPlaner.java](../bridge/src/main/java/de/lightrixx/punish/core/BukkitAuftragsPlaner.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/storage/BukkitOfflineVerzeichnis.java](../bridge/src/main/java/de/lightrixx/punish/storage/BukkitOfflineVerzeichnis.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/storage/BukkitYamlSpeicher.java](../bridge/src/main/java/de/lightrixx/punish/storage/BukkitYamlSpeicher.java) | gelesen / gemeinsame Muster verglichen |
| [bridge/src/main/java/de/lightrixx/punish/storage/YamlUtil.java](../bridge/src/main/java/de/lightrixx/punish/storage/YamlUtil.java) | gelesen / gemeinsame Muster verglichen |

### bridge-1.21

| Datei | Inhaltsprüfung |
| --- | --- |
| [bridge-1.21/src/main/java/de/lightrixx/punish/bridge/BridgeEnforcementListener.java](../bridge-1.21/src/main/java/de/lightrixx/punish/bridge/BridgeEnforcementListener.java) | API-spezifisch gelesen und mit bridge verglichen |
| [bridge-1.21/src/main/java/de/lightrixx/punish/bridge/PunishBridge.java](../bridge-1.21/src/main/java/de/lightrixx/punish/bridge/PunishBridge.java) | API-spezifisch gelesen und mit bridge verglichen |

## Tests und Testhilfen

Geänderte und neue Tests wurden einschließlich ihrer Assertions geprüft. Bei den übrigen Tests erfolgte die Inhaltsprüfung anhand der zugehörigen Abläufe und ausgewählter Fälle; eine vollständige Zeilenlesung jeder Testdatei wird nicht behauptet. Alle aktivierten Testsuiten liefen im vollständigen Clean-Verify-Build. Für bridge-1.21 werden die gemeinsamen Tests aus bridge eingebunden; nur FixRegressionTest wird separat gepflegt.

### common

| Testdatei | Inhaltsprüfung | Tests / Fehler / übersprungen |
| --- | --- | --- |
| [common/src/test/java/de/lightrixx/punish/chatfilter/BertWordPieceTokenizerTest.java](../common/src/test/java/de/lightrixx/punish/chatfilter/BertWordPieceTokenizerTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 11 / 0 / 2 |
| [common/src/test/java/de/lightrixx/punish/chatfilter/TextHashTest.java](../common/src/test/java/de/lightrixx/punish/chatfilter/TextHashTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/chatfilter/TextNormalisiererTest.java](../common/src/test/java/de/lightrixx/punish/chatfilter/TextNormalisiererTest.java) | geändert/neu: Assertions und Verhalten geprüft | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/chatfilter/VocabLizenzGuardTest.java](../common/src/test/java/de/lightrixx/punish/chatfilter/VocabLizenzGuardTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/chatfilter/WortlistenFilterTest.java](../common/src/test/java/de/lightrixx/punish/chatfilter/WortlistenFilterTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 15 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/FehlerpfadTest.java](../common/src/test/java/de/lightrixx/punish/command/FehlerpfadTest.java) | geändert/neu: Assertions und Verhalten geprüft | 11 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/ListenVorschauSchutzTest.java](../common/src/test/java/de/lightrixx/punish/command/ListenVorschauSchutzTest.java) | geändert/neu: Assertions und Verhalten geprüft | 10 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/MassenRueckstauTest.java](../common/src/test/java/de/lightrixx/punish/command/MassenRueckstauTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishDiagnosticsCommandTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishDiagnosticsCommandTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishEditDauerPermTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishEditDauerPermTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishEditRechtTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishEditRechtTest.java) | geändert/neu: Assertions und Verhalten geprüft | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishHelpCommandBetaTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishHelpCommandBetaTest.java) | geändert/neu: Assertions und Verhalten geprüft | 17 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishStatusPaginationTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishStatusPaginationTest.java) | geändert/neu: Assertions und Verhalten geprüft | 11 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishUndoSicherheitTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishUndoSicherheitTest.java) | geändert/neu: Assertions und Verhalten geprüft | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/PunishVersionCommandTest.java](../common/src/test/java/de/lightrixx/punish/command/PunishVersionCommandTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/ScopeParserTest.java](../common/src/test/java/de/lightrixx/punish/command/ScopeParserTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 21 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/TabHilfeTest.java](../common/src/test/java/de/lightrixx/punish/command/TabHilfeTest.java) | geändert/neu: Assertions und Verhalten geprüft | 12 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/command/VerstossStufenAngabeTest.java](../common/src/test/java/de/lightrixx/punish/command/VerstossStufenAngabeTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/core/RangBuendelTest.java](../common/src/test/java/de/lightrixx/punish/core/RangBuendelTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/core/VorschlagTest.java](../common/src/test/java/de/lightrixx/punish/core/VorschlagTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/fix/FixPaketRegressionTest.java](../common/src/test/java/de/lightrixx/punish/fix/FixPaketRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 30 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/hook/LuckPermsZugangTest.java](../common/src/test/java/de/lightrixx/punish/hook/LuckPermsZugangTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/BanRecordTest.java](../common/src/test/java/de/lightrixx/punish/model/BanRecordTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/FreezeRecordTest.java](../common/src/test/java/de/lightrixx/punish/model/FreezeRecordTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/HistoryTypeTest.java](../common/src/test/java/de/lightrixx/punish/model/HistoryTypeTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/IpBanRecordTest.java](../common/src/test/java/de/lightrixx/punish/model/IpBanRecordTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 16 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/ModerationsAblaufTest.java](../common/src/test/java/de/lightrixx/punish/model/ModerationsAblaufTest.java) | geändert/neu: Assertions und Verhalten geprüft | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/ServerScopeTest.java](../common/src/test/java/de/lightrixx/punish/model/ServerScopeTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/StrafAblaufGrenzenTest.java](../common/src/test/java/de/lightrixx/punish/model/StrafAblaufGrenzenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 6 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/VerstossKennungTest.java](../common/src/test/java/de/lightrixx/punish/model/VerstossKennungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/model/VerstossStufeTest.java](../common/src/test/java/de/lightrixx/punish/model/VerstossStufeTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 22 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/DirektTunnelTest.java](../common/src/test/java/de/lightrixx/punish/net/DirektTunnelTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollChatfilterTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollChatfilterTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 12 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollDecoderFuzzTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollDecoderFuzzTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollGrenzenTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollGrenzenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollSequenzTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollSequenzTest.java) | geändert/neu: Assertions und Verhalten geprüft | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 23 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollTextSyncTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollTextSyncTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 8 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/ProtokollUpdateTest.java](../common/src/test/java/de/lightrixx/punish/net/ProtokollUpdateTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/TunnelSignaturGroesseTest.java](../common/src/test/java/de/lightrixx/punish/net/TunnelSignaturGroesseTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/TunnelSignaturTest.java](../common/src/test/java/de/lightrixx/punish/net/TunnelSignaturTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 13 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/net/TunnelSitzungTest.java](../common/src/test/java/de/lightrixx/punish/net/TunnelSitzungTest.java) | geändert/neu: Assertions und Verhalten geprüft | 6 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/AutoBannSnapshotFehlerTest.java](../common/src/test/java/de/lightrixx/punish/service/AutoBannSnapshotFehlerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 8 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/BroadcastServiceVerpasstTest.java](../common/src/test/java/de/lightrixx/punish/service/BroadcastServiceVerpasstTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/GranularSchutzTest.java](../common/src/test/java/de/lightrixx/punish/service/GranularSchutzTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 8 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/HistoryBeobachterTest.java](../common/src/test/java/de/lightrixx/punish/service/HistoryBeobachterTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/MuteAllTimeoutAllTest.java](../common/src/test/java/de/lightrixx/punish/service/MuteAllTimeoutAllTest.java) | geändert/neu: Assertions und Verhalten geprüft | 21 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/ReportServiceTest.java](../common/src/test/java/de/lightrixx/punish/service/ReportServiceTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 13 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/SchutzErgebnisTest.java](../common/src/test/java/de/lightrixx/punish/service/SchutzErgebnisTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/SchutzNieGesehenTest.java](../common/src/test/java/de/lightrixx/punish/service/SchutzNieGesehenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/VerstossVerfallTest.java](../common/src/test/java/de/lightrixx/punish/service/VerstossVerfallTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 10 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/service/WarnEskalationTest.java](../common/src/test/java/de/lightrixx/punish/service/WarnEskalationTest.java) | geändert/neu: Assertions und Verhalten geprüft | 16 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/AuditHistoryStatusTest.java](../common/src/test/java/de/lightrixx/punish/storage/AuditHistoryStatusTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/AuditLoeschungTest.java](../common/src/test/java/de/lightrixx/punish/storage/AuditLoeschungTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/AuditPersistenzTest.java](../common/src/test/java/de/lightrixx/punish/storage/AuditPersistenzTest.java) | geändert/neu: Assertions und Verhalten geprüft | 13 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/BanDoppelAusfuehrungTest.java](../common/src/test/java/de/lightrixx/punish/storage/BanDoppelAusfuehrungTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/DateiSicherungTest.java](../common/src/test/java/de/lightrixx/punish/storage/DateiSicherungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/HistoryArchivUeberschussTest.java](../common/src/test/java/de/lightrixx/punish/storage/HistoryArchivUeberschussTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/HistoryNebenlaeufigkeitTest.java](../common/src/test/java/de/lightrixx/punish/storage/HistoryNebenlaeufigkeitTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/MojibakeRegressionTest.java](../common/src/test/java/de/lightrixx/punish/storage/MojibakeRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlBanRepositoryTest.java](../common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlBanRepositoryTest.java) | geändert/neu: Assertions und Verhalten geprüft | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlEchtIntegrationTest.java](../common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlEchtIntegrationTest.java) | geändert/neu: Assertions und Verhalten geprüft | 8 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlKonfigurationTest.java](../common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlKonfigurationTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlKonfigurationUrlTest.java](../common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlKonfigurationUrlTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlNetzZeitlimitTest.java](../common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlNetzZeitlimitTest.java) | geändert/neu: Assertions und Verhalten geprüft | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlSchemaTest.java](../common/src/test/java/de/lightrixx/punish/storage/mysql/MysqlSchemaTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/PlayerCacheAltsTest.java](../common/src/test/java/de/lightrixx/punish/storage/PlayerCacheAltsTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/PlayerCacheCanonicalIpTest.java](../common/src/test/java/de/lightrixx/punish/storage/PlayerCacheCanonicalIpTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/PlayerCacheLoeschFehlerTest.java](../common/src/test/java/de/lightrixx/punish/storage/PlayerCacheLoeschFehlerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 3 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/PlayerCacheMojangAntwortGroesseTest.java](../common/src/test/java/de/lightrixx/punish/storage/PlayerCacheMojangAntwortGroesseTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/PlayerCacheMojangTest.java](../common/src/test/java/de/lightrixx/punish/storage/PlayerCacheMojangTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/QuarantaeneUebernahmeTest.java](../common/src/test/java/de/lightrixx/punish/storage/QuarantaeneUebernahmeTest.java) | geändert/neu: Assertions und Verhalten geprüft | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/ReportRepositoryTest.java](../common/src/test/java/de/lightrixx/punish/storage/ReportRepositoryTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/ReportZaehlerFehlerTest.java](../common/src/test/java/de/lightrixx/punish/storage/ReportZaehlerFehlerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 3 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/ReportZaehlerMetaTest.java](../common/src/test/java/de/lightrixx/punish/storage/ReportZaehlerMetaTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/SpeicherTransaktionTest.java](../common/src/test/java/de/lightrixx/punish/storage/SpeicherTransaktionTest.java) | geändert/neu: Assertions und Verhalten geprüft | 8 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/VerpassteBroadcastsMigrationTest.java](../common/src/test/java/de/lightrixx/punish/storage/VerpassteBroadcastsMigrationTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/VerpassteBroadcastsRepositoryTest.java](../common/src/test/java/de/lightrixx/punish/storage/VerpassteBroadcastsRepositoryTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 6 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/storage/VerstossHistoryKoaleszierungTest.java](../common/src/test/java/de/lightrixx/punish/storage/VerstossHistoryKoaleszierungTest.java) | geändert/neu: Assertions und Verhalten geprüft | 1 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/update/BegrenzterDownloadTest.java](../common/src/test/java/de/lightrixx/punish/update/BegrenzterDownloadTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/update/GithubHttpAbrufTest.java](../common/src/test/java/de/lightrixx/punish/update/GithubHttpAbrufTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/update/HangarEchteApiTest.java](../common/src/test/java/de/lightrixx/punish/update/HangarEchteApiTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 9 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/update/HangarRedirectTest.java](../common/src/test/java/de/lightrixx/punish/update/HangarRedirectTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/update/UpdateVergleichTest.java](../common/src/test/java/de/lightrixx/punish/update/UpdateVergleichTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 14 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/util/BuildNumberTest.java](../common/src/test/java/de/lightrixx/punish/util/BuildNumberTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 36 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/util/MiniMessageUtilTest.java](../common/src/test/java/de/lightrixx/punish/util/MiniMessageUtilTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/util/StartBannerTest.java](../common/src/test/java/de/lightrixx/punish/util/StartBannerTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/util/TimeParserTest.java](../common/src/test/java/de/lightrixx/punish/util/TimeParserTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 30 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/util/ZeitFormatTest.java](../common/src/test/java/de/lightrixx/punish/util/ZeitFormatTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [common/src/test/java/de/lightrixx/punish/util/ZeitFormatThreadSafetyTest.java](../common/src/test/java/de/lightrixx/punish/util/ZeitFormatThreadSafetyTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
### velocity

| Testdatei | Inhaltsprüfung | Tests / Fehler / übersprungen |
| --- | --- | --- |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ArtefaktZuordnungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ArtefaktZuordnungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/BridgeSicherheitRegressionTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/BridgeSicherheitRegressionTest.java) | geändert/neu: Assertions und Verhalten geprüft | 62 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/BrueckenKanalAbweisungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/BrueckenKanalAbweisungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ChatfilterBefehlTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ChatfilterBefehlTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 20 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ChatfilterStaffelServiceTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ChatfilterStaffelServiceTest.java) | geändert/neu: Assertions und Verhalten geprüft | 10 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ChatfilterSyncRechtTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ChatfilterSyncRechtTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/DiscordBenachrichtigungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/DiscordBenachrichtigungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/IpRetentionVerdrahtungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/IpRetentionVerdrahtungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/KatalogSeiteTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/KatalogSeiteTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/KonfigurationsGrenzenTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/KonfigurationsGrenzenTest.java) | geändert/neu: Assertions und Verhalten geprüft | 5 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/LegacyMigrationVollstaendigTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/LegacyMigrationVollstaendigTest.java) | geändert/neu: Assertions und Verhalten geprüft | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/LizenzRessourcenTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/LizenzRessourcenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/LuckPermsKontextRechnerTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/LuckPermsKontextRechnerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 1 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ModellVerteilungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ModellVerteilungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 12 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsBefehlTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsBefehlTest.java) | geändert/neu: Assertions und Verhalten geprüft | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsDienstTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsDienstTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 11 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsGuiTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsGuiTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsPersistenzTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsPersistenzTest.java) | geändert/neu: Assertions und Verhalten geprüft | 5 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsSpeicherMysqlTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ModerationsSpeicherMysqlTest.java) | geändert/neu: Assertions und Verhalten geprüft | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/MysqlMigrationEchtTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/MysqlMigrationEchtTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/PermissionsKonsistenzTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/PermissionsKonsistenzTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 9 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/PlatzhalterDienstKonfigPunkteTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/PlatzhalterDienstKonfigPunkteTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/PunishExportCommandTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/PunishExportCommandTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/PunishStatsCommandTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/PunishStatsCommandTest.java) | geändert/neu: Assertions und Verhalten geprüft | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/PunishUndoCommandTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/PunishUndoCommandTest.java) | geändert/neu: Assertions und Verhalten geprüft | 8 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/PunishVorlageCommandTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/PunishVorlageCommandTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 10 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/ReloadTeilfehlerRegressionTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/ReloadTeilfehlerRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/SnakeYamlSpeicherV4Test.java](../velocity/src/test/java/de/lightrixx/punish/velocity/SnakeYamlSpeicherV4Test.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/StartFehlerRessourcenTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/StartFehlerRessourcenTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/StrafkatalogBefehlTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/StrafkatalogBefehlTest.java) | geändert/neu: Assertions und Verhalten geprüft | 7 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/TextVerteilungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/TextVerteilungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 15 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/TrefferBindungTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/TrefferBindungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/TunnelAllowlistVollstaendigkeitTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/TunnelAllowlistVollstaendigkeitTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/TunnelRateBegrenzerTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/TunnelRateBegrenzerTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/TunnelSequenzTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/TunnelSequenzTest.java) | geändert/neu: Assertions und Verhalten geprüft | 20 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/TunnelTestHilfe.java](../velocity/src/test/java/de/lightrixx/punish/velocity/TunnelTestHilfe.java) | geändert/neu: Assertions und Verhalten geprüft | Testhilfe, mitkompiliert |
| [velocity/src/test/java/de/lightrixx/punish/velocity/UpdateStagingTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/UpdateStagingTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 10 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VelocityAuftragsPlanerTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VelocityAuftragsPlanerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VelocityKonfigurationSetupTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VelocityKonfigurationSetupTest.java) | geändert/neu: Assertions und Verhalten geprüft | 17 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VelocitySetupBefehlTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VelocitySetupBefehlTest.java) | geändert/neu: Assertions und Verhalten geprüft | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VelocityUpdateBefehlTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VelocityUpdateBefehlTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 24 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VelocityVerzeichnisOfflineTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VelocityVerzeichnisOfflineTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VorabMigrationFehlerTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VorabMigrationFehlerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 6 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VorschlagListenTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VorschlagListenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VpnBlocklistenDienstTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VpnBlocklistenDienstTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 36 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/VpnErweiterungenTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/VpnErweiterungenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 13 / 0 / 0 |
| [velocity/src/test/java/de/lightrixx/punish/velocity/WarnAblaufTest.java](../velocity/src/test/java/de/lightrixx/punish/velocity/WarnAblaufTest.java) | geändert/neu: Assertions und Verhalten geprüft | 4 / 0 / 0 |
### bridge

| Testdatei | Inhaltsprüfung | Tests / Fehler / übersprungen |
| --- | --- | --- |
| [bridge/src/test/java/de/lightrixx/punish/bridge/BridgeDateienTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/BridgeDateienTest.java) | geändert/neu: Assertions und Verhalten geprüft | 15 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/BridgeKonfigurationsGrenzenTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/BridgeKonfigurationsGrenzenTest.java) | geändert/neu: Assertions und Verhalten geprüft | 4 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/BridgeShadeGuardTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/BridgeShadeGuardTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/BridgeUpdaterTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/BridgeUpdaterTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 9 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/BrigadierHinweisTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/BrigadierHinweisTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 22 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/BukkitAuftragsPlanerTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/BukkitAuftragsPlanerTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/CacheSyncAbbruchTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/CacheSyncAbbruchTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 6 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/CacheSyncFramingTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/CacheSyncFramingTest.java) | geändert/neu: Assertions und Verhalten geprüft | 11 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterKonfigurationTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterKonfigurationTest.java) | geändert/neu: Assertions und Verhalten geprüft | 16 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterServiceTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ChatfilterServiceTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 24 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ModellEmpfaengerTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ModellEmpfaengerTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/OnnxToxicityServiceTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/OnnxToxicityServiceTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 17 / 0 / 2 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ServerThreadSkipRegressionTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/chatfilter/ServerThreadSkipRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/ChatfilterBeobachtungTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/ChatfilterBeobachtungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/FallbackDenyRegressionTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/FallbackDenyRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/FixRegressionTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/FixRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 19 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiBetaTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiBetaTest.java) | geändert/neu: Assertions und Verhalten geprüft | 6 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiDatenDienstTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiDatenDienstTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 6 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiScopeTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiScopeTest.java) | geändert/neu: Assertions und Verhalten geprüft | 3 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiSitzungTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/gui/GuiSitzungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 12 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/IpMuteCacheKanonischTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/IpMuteCacheKanonischTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/JarEmpfaengerTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/JarEmpfaengerTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 14 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/KanalHelloTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/KanalHelloTest.java) | geändert/neu: Assertions und Verhalten geprüft | 9 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/KanalSequenzResetTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/KanalSequenzResetTest.java) | geändert/neu: Assertions und Verhalten geprüft | 1 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/KanalTunnelTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/KanalTunnelTest.java) | geändert/neu: Assertions und Verhalten geprüft | 16 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/MuteCacheV4Test.java](../bridge/src/test/java/de/lightrixx/punish/bridge/MuteCacheV4Test.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/papi/PunishExpansionTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/papi/PunishExpansionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 6 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/PunishBridgeChatfilterSchalterTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/PunishBridgeChatfilterSchalterTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 5 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/PunishBridgeTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/PunishBridgeTest.java) | geändert/neu: Assertions und Verhalten geprüft | 8 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/ReportTabSchutzTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/ReportTabSchutzTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 4 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/SpielerloserTunnelTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/SpielerloserTunnelTest.java) | geändert/neu: Assertions und Verhalten geprüft | 2 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/TabVorschlagIpTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/TabVorschlagIpTest.java) | geändert/neu: Assertions und Verhalten geprüft | 20 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/TextEmpfaengerTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/TextEmpfaengerTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 3 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/TunnelAuthBremseTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/TunnelAuthBremseTest.java) | geändert/neu: Assertions und Verhalten geprüft | 4 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/TunnelNormalisierungTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/TunnelNormalisierungTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/TunnelTestHilfe.java](../bridge/src/test/java/de/lightrixx/punish/bridge/TunnelTestHilfe.java) | geändert/neu: Assertions und Verhalten geprüft | Testhilfe, mitkompiliert |
| [bridge/src/test/java/de/lightrixx/punish/bridge/VentureChatRegressionTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/VentureChatRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 7 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/VorlagenAliasTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/VorlagenAliasTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
| [bridge/src/test/java/de/lightrixx/punish/bridge/VorschlagListenTest.java](../bridge/src/test/java/de/lightrixx/punish/bridge/VorschlagListenTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 2 / 0 / 0 |
### bridge-1.21

| Testdatei | Inhaltsprüfung | Tests / Fehler / übersprungen |
| --- | --- | --- |
| [bridge-1.21/src/test/java/de/lightrixx/punish/bridge/FixRegressionTest.java](../bridge-1.21/src/test/java/de/lightrixx/punish/bridge/FixRegressionTest.java) | bereichsweise Inhaltsprüfung; keine vollständige Zeilenlesung behauptet | 20 / 0 / 0 |

Die übrigen gemeinsamen Tests sind im obigen bridge-Inventar aufgeführt und wurden in dieser Variante erneut ausgeführt.

## Ressourcen, Werkzeuge, Metadaten und Dokumentation

Die Konfigurations-/Nachrichtenschlüssel und Rollen wurden mit dem Code verglichen. Binäre Schriften und vollständige Lizenztexte wurden als unveränderte Bestände verglichen; sie wurden weder neu gestaltet noch rechtlich neu bewertet. Standard-, Handbuch- und Versionsprüfungen ergänzen die Inhaltsprüfung. Keine Änderungen anderer Plugin-Repositories; kein pauschaler sync-standard --write.

| Datei | Prüfumfang |
| --- | --- |
| [.editorconfig](../.editorconfig) | Projektbestand / Encoding und Ablage geprüft |
| [.gitattributes](../.gitattributes) | Projektbestand / Encoding und Ablage geprüft |
| [.github/workflows/build.yml](../.github/workflows/build.yml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [.github/workflows/pages.yml](../.github/workflows/pages.yml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [.gitignore](../.gitignore) | Projektbestand / Encoding und Ablage geprüft |
| [.mvn/jvm.config](../.mvn/jvm.config) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [LICENSE](../LICENSE) | Lizenz-/Schriftbestand unverändert verglichen |
| [README.md](../README.md) | Inhalt, Version, Verträge und Links verglichen; historischer Changelog erhalten |
| [bridge-1.21/pom.xml](../bridge-1.21/pom.xml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [bridge-1.21/src/main/resources/META-INF/LICENSE-ONNX-Runtime.txt](../bridge-1.21/src/main/resources/META-INF/LICENSE-ONNX-Runtime.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/META-INF/THIRD-PARTY-NOTICES.txt](../bridge-1.21/src/main/resources/META-INF/THIRD-PARTY-NOTICES.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/broadcasts.yml](../bridge-1.21/src/main/resources/config/broadcasts.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/chatfilter.yml](../bridge-1.21/src/main/resources/config/chatfilter.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/general.yml](../bridge-1.21/src/main/resources/config/general.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/gui.yml](../bridge-1.21/src/main/resources/config/gui.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/messages.yml](../bridge-1.21/src/main/resources/config/messages.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/screens.yml](../bridge-1.21/src/main/resources/config/screens.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/config/wortliste.txt](../bridge-1.21/src/main/resources/config/wortliste.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge-1.21/src/main/resources/plugin.yml](../bridge-1.21/src/main/resources/plugin.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/pom.xml](../bridge/pom.xml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [bridge/src/main/resources/META-INF/LICENSE-ONNX-Runtime.txt](../bridge/src/main/resources/META-INF/LICENSE-ONNX-Runtime.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/META-INF/THIRD-PARTY-NOTICES.txt](../bridge/src/main/resources/META-INF/THIRD-PARTY-NOTICES.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/broadcasts.yml](../bridge/src/main/resources/config/broadcasts.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/chatfilter.yml](../bridge/src/main/resources/config/chatfilter.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/general.yml](../bridge/src/main/resources/config/general.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/gui.yml](../bridge/src/main/resources/config/gui.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/messages.yml](../bridge/src/main/resources/config/messages.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/screens.yml](../bridge/src/main/resources/config/screens.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/config/wortliste.txt](../bridge/src/main/resources/config/wortliste.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [bridge/src/main/resources/plugin.yml](../bridge/src/main/resources/plugin.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [build_all_jars.bat](../build_all_jars.bat) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [common/pom.xml](../common/pom.xml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [docs/index.html](../docs/index.html) | Inhalt, Version, Verträge und Links verglichen; historischer Changelog erhalten |
| [docs/licenses/JetBrainsMono-OFL.txt](../docs/licenses/JetBrainsMono-OFL.txt) | Lizenz-/Schriftbestand unverändert verglichen |
| [docs/licenses/PROJECT.txt](../docs/licenses/PROJECT.txt) | Lizenz-/Schriftbestand unverändert verglichen |
| [docs/licenses/Poppins-OFL.txt](../docs/licenses/Poppins-OFL.txt) | Lizenz-/Schriftbestand unverändert verglichen |
| [docs/licenses/PunishSystem-MIT.txt](../docs/licenses/PunishSystem-MIT.txt) | Lizenz-/Schriftbestand unverändert verglichen |
| [pom.xml](../pom.xml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/build.ps1](../scripts/build.ps1) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/bump-build.ps1](../scripts/bump-build.ps1) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/chatfilter-modell-laden.ps1](../scripts/chatfilter-modell-laden.ps1) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/check-docs.py](../scripts/check-docs.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/check-standard.py](../scripts/check-standard.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/check-version.py](../scripts/check-version.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/command_standard.py](../scripts/command_standard.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/dev-test.ps1](../scripts/dev-test.ps1) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/documentation.py](../scripts/documentation.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/prepare-release.py](../scripts/prepare-release.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/project.json](../scripts/project.json) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/project_tools.py](../scripts/project_tools.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/set-version.py](../scripts/set-version.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/standard.json](../scripts/standard.json) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/sync-standard.py](../scripts/sync-standard.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/templates/FamilienBefehle.java.template](../scripts/templates/FamilienBefehle.java.template) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/templates/FamilienBefehleTest.java.template](../scripts/templates/FamilienBefehleTest.java.template) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/templates/PluginUpdater.java.template](../scripts/templates/PluginUpdater.java.template) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/templates/UpdateDatei.java.template](../scripts/templates/UpdateDatei.java.template) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/templates/UpdateEinstellungen.java.template](../scripts/templates/UpdateEinstellungen.java.template) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/templates/UpdateReloadTest.java.template](../scripts/templates/UpdateReloadTest.java.template) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/test-tools.ps1](../scripts/test-tools.ps1) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [scripts/test_project_tools.py](../scripts/test_project_tools.py) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [velocity/pom.xml](../velocity/pom.xml) | gelesen; Struktur-/Werkzeug- bzw. Maven-Prüfungen |
| [velocity/src/main/resources/META-INF/LICENSE-HikariCP.txt](../velocity/src/main/resources/META-INF/LICENSE-HikariCP.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/META-INF/THIRD-PARTY-NOTICES.txt](../velocity/src/main/resources/META-INF/THIRD-PARTY-NOTICES.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/config/broadcasts.yml](../velocity/src/main/resources/config/broadcasts.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/config/general.yml](../velocity/src/main/resources/config/general.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/config/gui.yml](../velocity/src/main/resources/config/gui.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/config/messages.yml](../velocity/src/main/resources/config/messages.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/config/screens.yml](../velocity/src/main/resources/config/screens.yml) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/config/wortliste.txt](../velocity/src/main/resources/config/wortliste.txt) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
| [velocity/src/main/resources/velocity-plugin.json](../velocity/src/main/resources/velocity-plugin.json) | inhaltlich und im Plattform-/Schlüsselvergleich geprüft; gepackte Ressourcen nach Build geprüft |
