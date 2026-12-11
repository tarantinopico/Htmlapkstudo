package com.example.data

import com.example.model.BRIDGE_CONTRACT_VERSION

data class SdkMethodDoc(
    val module: String,
    val signature: String,
    val returnType: String,
    val descriptionCs: String,
    val exampleJs: String
)

object SdkDocsCatalog {

    val allMethods: List<SdkMethodDoc> = listOf(
        // Handshake & Permissions
        SdkMethodDoc("core", "AndroidBridge.ready()", "Promise<ReadyInfo>", "Provede handshake s nativním runtime a vrátí aktivní moduly.", "const info = await AndroidBridge.ready();"),
        SdkMethodDoc("permissions", "permissions.check(name)", "Promise<PermissionState>", "Vrátí skutečný stav oprávnění (MANAGE_EXTERNAL_STORAGE, INTERNET, VIBRATE).", "await AndroidBridge.permissions.check('MANAGE_EXTERNAL_STORAGE');"),
        SdkMethodDoc("permissions", "permissions.request(name)", "Promise<PermissionState>", "Pro all-files otevře systémové nastavení a po návratu zkontroluje stav.", "await AndroidBridge.permissions.request('MANAGE_EXTERNAL_STORAGE');"),
        SdkMethodDoc("permissions", "permissions.getAll()", "Promise<PermissionState[]>", "Vrátí stav všech deklarovaných typů oprávnění.", "await AndroidBridge.permissions.getAll();"),
        SdkMethodDoc("permissions", "permissions.openSettings()", "Promise<boolean>", "Otevře systémové nastavení detailu aplikace.", "await AndroidBridge.permissions.openSettings();"),

        // Files
        SdkMethodDoc("files", "files.getRoots()", "Promise<Root[]>", "Vrátí dostupné kořeny úložiště (app, shared, sd, usb, saf).", "const roots = await AndroidBridge.files.getRoots();"),
        SdkMethodDoc("files", "files.list(directory, options?)", "Promise<Page<FileEntry>>", "Stránkovaný výpis složky (limit 1–500, sort, includeHidden).", "await AndroidBridge.files.list(root.ref, { limit: 100 });"),
        SdkMethodDoc("files", "files.stat(ref)", "Promise<FileEntry>", "Vrátí metadata souboru nebo složky.", "await AndroidBridge.files.stat(ref);"),
        SdkMethodDoc("files", "files.exists(ref)", "Promise<boolean>", "Ověří existenci položky v povoleném kořeni.", "await AndroidBridge.files.exists(ref);"),
        SdkMethodDoc("files", "files.getParent(ref)", "Promise<Ref|null>", "Vrátí rodičovský ref v rámci povoleného kořene.", "await AndroidBridge.files.getParent(ref);"),
        SdkMethodDoc("files", "files.search(directory, query, options?)", "Promise<Page<FileEntry>>", "Rekurzivní vyhledávání názvů bez rozlišení velikosti písmen s podporou cancel.", "await AndroidBridge.files.search(dir, 'pdf', { recursive: true });"),
        SdkMethodDoc("files", "files.getStorageInfo(ref)", "Promise<StorageInfo>", "Kapacita a volné místo příslušného svazku.", "await AndroidBridge.files.getStorageInfo(root.ref);"),
        SdkMethodDoc("files", "files.getMimeType(ref)", "Promise<string>", "Určí MIME typ položky.", "await AndroidBridge.files.getMimeType(fileRef);"),
        SdkMethodDoc("files", "files.mkdir(parent, name)", "Promise<FileEntry>", "Vytvoří jednu novou podsložku.", "await AndroidBridge.files.mkdir(dirRef, 'Dokumenty');"),
        SdkMethodDoc("files", "files.createFile(parent, name, mimeType?)", "Promise<FileEntry>", "Vytvoří prázdný soubor (nepřepíše existující).", "await AndroidBridge.files.createFile(dirRef, 'log.txt', 'text/plain');"),
        SdkMethodDoc("files", "files.readText(ref, options?)", "Promise<string>", "Přečte UTF-8 textový soubor do max 1 MiB.", "await AndroidBridge.files.readText(fileRef);"),
        SdkMethodDoc("files", "files.writeText(ref, text)", "Promise<FileEntry>", "Zapíše UTF-8 text do existujícího souboru (max 1 MiB).", "await AndroidBridge.files.writeText(fileRef, 'Ahoj');"),
        SdkMethodDoc("files", "files.readBytes(ref, offset?, length?)", "Promise<{base64,bytesRead,eof}>", "Přečte binární výřez souboru v Base64 (max 1 MiB).", "await AndroidBridge.files.readBytes(fileRef, 0, 65536);"),
        SdkMethodDoc("files", "files.writeBytes(ref, base64, options?)", "Promise<FileEntry>", "Zapíše Base64 bajty s volitelným offsetem a truncate.", "await AndroidBridge.files.writeBytes(fileRef, 'SGVsbG8=');"),
        SdkMethodDoc("files", "files.append(ref, text)", "Promise<FileEntry>", "Připojí UTF-8 text na konec existujícího souboru.", "await AndroidBridge.files.append(fileRef, '\\nDalší řádek');"),
        SdkMethodDoc("files", "files.copy(source, destinationDir, options?)", "Promise<TransferResult>", "Nativní streamované kopírování s progress a cancel.", "await AndroidBridge.files.copy(src, dstDir, { conflict: 'rename' });"),
        SdkMethodDoc("files", "files.move(source, destinationDir, options?)", "Promise<TransferResult>", "Nativní přesun včetně cross-storage copy+verify+delete.", "await AndroidBridge.files.move(src, dstDir);"),
        SdkMethodDoc("files", "files.rename(ref, newName, options?)", "Promise<FileEntry>", "Přejmenuje položku v témže rodiči.", "await AndroidBridge.files.rename(ref, 'novy.txt');"),
        SdkMethodDoc("files", "files.delete(ref, options?)", "Promise<{deleted:boolean}>", "Nevratné smazání s povinným nativním potvrzením.", "await AndroidBridge.files.delete(ref, { recursive: true });"),
        SdkMethodDoc("files", "files.zip(sources, destinationDir, archiveName, options?)", "Promise<TransferResult>", "Nativní komprese vybraných cest do .zip archivu.", "await AndroidBridge.files.zip([ref1], dstDir, 'zaloha.zip');"),
        SdkMethodDoc("files", "files.unzip(archive, destinationDir, options?)", "Promise<TransferResult>", "Bezpečné rozbalení s ochranou proti Zip Slip a Zip Bomb.", "await AndroidBridge.files.unzip(zipRef, dstDir);"),
        SdkMethodDoc("files", "files.cancelOperation(operationId)", "Promise<boolean>", "Požádá o zrušení běžící souborové operace.", "await AndroidBridge.files.cancelOperation(opId);"),
        SdkMethodDoc("files", "files.pickFile(options?)", "Promise<FileEntry[]>", "Systémový výběr jednoho nebo více souborů přes SAF.", "await AndroidBridge.files.pickFile({ multiple: true });"),
        SdkMethodDoc("files", "files.pickDirectory(options?)", "Promise<Root>", "Systémový výběr složky přes SAF s persistencí grantu.", "await AndroidBridge.files.pickDirectory({ persist: true });"),
        SdkMethodDoc("files", "files.releaseGrant(ref)", "Promise<boolean>", "Uvolní persistovaný SAF grant.", "await AndroidBridge.files.releaseGrant(safRoot.ref);"),
        SdkMethodDoc("files", "files.open(ref, mimeType?)", "Promise<boolean>", "Otevře soubor v externí aplikaci (ACTION_VIEW).", "await AndroidBridge.files.open(fileRef);"),
        SdkMethodDoc("files", "files.share(refs)", "Promise<boolean>", "Sdílí soubory přes systémový chooser s dočasným grantem.", "await AndroidBridge.files.share([fileRef]);"),
        SdkMethodDoc("files", "files.getThumbnail(ref, options?)", "Promise<string|null>", "Vrátí data URI zmenšeného náhledu obrázku.", "await AndroidBridge.files.getThumbnail(imgRef, { width: 128 });"),
        SdkMethodDoc("files", "files.getContentUrl(ref)", "Promise<string>", "Vytvoří krátkodobou HTTPS URL s podporou Range pro média (bez HTML/JS/SVG).", "const url = await AndroidBridge.files.getContentUrl(videoRef);"),
        SdkMethodDoc("files", "files.revokeContentUrl(url)", "Promise<boolean>", "Zneplatní dříve vytvořenou media URL.", "await AndroidBridge.files.revokeContentUrl(url);"),

        // Haptics
        SdkMethodDoc("haptics", "haptics.isSupported()", "Promise<boolean>", "Ověří přítomnost vibrátoru.", "await AndroidBridge.haptics.isSupported();"),
        SdkMethodDoc("haptics", "haptics.vibrate(ms)", "Promise<boolean>", "Jednorázová vibrace 1–5000 ms.", "await AndroidBridge.haptics.vibrate(60);"),
        SdkMethodDoc("haptics", "haptics.pattern(timings)", "Promise<boolean>", "Vzor vibrací bez opakování (max 32 prvků, 10 s).", "await AndroidBridge.haptics.pattern([0, 40, 80, 40]);"),
        SdkMethodDoc("haptics", "haptics.click() / success() / error() / cancel()", "Promise<boolean>", "Předdefinované haptické odezvy a zrušení vibrace.", "await AndroidBridge.haptics.success();"),

        // Clipboard
        SdkMethodDoc("clipboard", "clipboard.readText()", "Promise<string|null>", "Přečte text ze schránky (pouze v popředí se zaměřením).", "await AndroidBridge.clipboard.readText();"),
        SdkMethodDoc("clipboard", "clipboard.writeText(text)", "Promise<boolean>", "Zkopíruje text (max 1 MiB) do schránky.", "await AndroidBridge.clipboard.writeText('text');"),
        SdkMethodDoc("clipboard", "clipboard.hasText() / clear()", "Promise<boolean>", "Kontrola a vymazání systémové schránky.", "await AndroidBridge.clipboard.hasText();"),

        // HTTP
        SdkMethodDoc("http", "http.request(method, url, options?)", "Promise<HttpResponse>", "Provede nativní HTTP/HTTPS požadavek na povoleného hosta (mimo WebView CORS).", "await AndroidBridge.http.get('https://example.com/');"),
        SdkMethodDoc("http", "http.get / post / put / patch / delete", "Promise<HttpResponse>", "Zkratky pro HTTP metody.", "await AndroidBridge.http.post(url, { body: { type: 'json', data: { a: 1 } } });"),
        SdkMethodDoc("http", "http.download(url, destinationDir, filename, options?)", "Promise<TransferResult>", "Streamované stažení velkého souboru s progress a cancel.", "await AndroidBridge.http.download(url, dir, 'data.bin');"),
        SdkMethodDoc("http", "http.upload(url, file, options?)", "Promise<HttpResponse>", "Multipart nahrání souboru s nativním souhlasem uživatele.", "await AndroidBridge.http.upload(url, fileRef);"),
        SdkMethodDoc("http", "http.cancel(operationId)", "Promise<boolean>", "Zruší běžící HTTP požadavek.", "await AndroidBridge.http.cancel(opId);"),

        // Device
        SdkMethodDoc("device", "device.getInfo() / getBattery() / getMemory() / getStorage()", "Promise<object>", "Standardní neidentifikující informace o zařízení.", "await AndroidBridge.device.getInfo();"),
        SdkMethodDoc("device", "device.getScreen() / getNetwork() / getLocale() / getTimeZone()", "Promise<object>", "Displej, aktivní síť, jazyky a časové pásmo.", "await AndroidBridge.device.getNetwork();"),
        SdkMethodDoc("device", "device.getAppInfo() / getCapabilities()", "Promise<object>", "Informace o aplikaci, aktivní moduly, oprávnění a limity SDK.", "await AndroidBridge.device.getCapabilities();"),

        // SystemUI, App, Screen, Share, Preferences, Dialog, Events
        SdkMethodDoc("systemUI", "systemUI.setStatusBar / setNavigationBar / setFullscreen / setEdgeToEdge / getInsets", "Promise<boolean|InsetsInfo>", "Ovládání barev a viditelnosti systémových lišt a zjištění WindowInsets v CSS px.", "await AndroidBridge.systemUI.getInsets();"),
        SdkMethodDoc("app", "app.getInfo / exit / setBackHandler / defaultBack / openSettings", "Promise<AppInfo|boolean>", "Životní cyklus a zachytávání systémového tlačítka Zpět.", "await AndroidBridge.app.setBackHandler(true);"),
        SdkMethodDoc("screen", "screen.setOrientation / setBrightness / keepAwake", "Promise<boolean>", "Orientace okna, jas (0–1/null) a zamezení zhasnutí obrazovky.", "await AndroidBridge.screen.keepAwake(true);"),
        SdkMethodDoc("share", "share.text(text, title?) / share.files(refs)", "Promise<boolean>", "Systémové sdílení textu a souborů.", "await AndroidBridge.share.text('Sdílený text');"),
        SdkMethodDoc("preferences", "preferences.get / set / has / remove / keys / clear", "Promise<Json|boolean|string[]>", "Lokální izolované JSON klíč-hodnota úložiště aplikace.", "await AndroidBridge.preferences.set('theme', 'dark');"),
        SdkMethodDoc("dialog", "dialog.alert / confirm / prompt", "Promise<boolean|string|null>", "Nativní Material 3 dialogy.", "await AndroidBridge.dialog.confirm({ message: 'Pokračovat?' });"),
        SdkMethodDoc("events", "events.on(name, cb) / events.off(subId)", "string / boolean", "Synchronní registrace odběrů (operationProgress, back, resume, pause, insetsChanged, networkChanged, permissionsChanged).", "const id = AndroidBridge.events.on('back', fn);")
    )

    fun exportActualMarkdownSummary(capabilitiesSummary: String): String = buildString {
        appendLine("# HTML APK Studio — Android Bridge SDK ($BRIDGE_CONTRACT_VERSION)")
        appendLine()
        appendLine("Aktuální implementace v tomto buildu:")
        appendLine()
        appendLine("```json")
        appendLine(capabilitiesSummary)
        appendLine("```")
        appendLine()
        appendLine("## Přehled implementovaných metod")
        appendLine()
        for (doc in allMethods) {
            appendLine("- **`${doc.signature}`** → `${doc.returnType}`: ${doc.descriptionCs}")
        }
    }
}
