# HTML APK Studio

Offline nativní Android aplikace (Kotlin + Jetpack Compose + Material Design 3, jeden modul `:app`, jedna `MainActivity`, `minSdk = 30`, `targetSdk = 36`), která umí přímo v telefonu **bez internetu, serveru, účtu, Firebase, NDK, rootu nebo Termuxu** vytvářet, podepisovat (v2/v3), ověřovat a exportovat samostatná instalovatelná APK ze statických HTML/CSS/JS projektů.

---

## 1. Architektura a striktní oddělení režimů

### Režim `Studio` vs. režim `Runtime`
- **Režim Studio** (výchozí stav bez `assets/runtime_config.json`):
  - Poskytuje správu projektů, integrovaný editor kódu (`JetBrains Mono`, zvýrazňování syntaxe, Undo/Redo, vyhledávání/nahrazení, autosave), konfigurátor aplikace a ikony, izolovaný sandbox náhled (`Náhled`), offline APK builder, trezor podpisových klíčů (`KeyVaultManager`) a dokumentaci SDK.
- **Režim Runtime** (aktivuje se výhradně přítomností neměnného `assets/runtime_config.json` vloženého při sestavení výsledného APK):
  - `MainActivity` vyhodnotí `RuntimeConfigLoader.resolveBootstrapMode(applicationContext)` ještě před inicializací jakéhokoli stavu Studia.
  - Při poškození nebo porušení invariantů `runtime_config.json` (např. `sourceMode = "url"` s `bridgeEnabled = true`, neplatný `packageName`, `..` v entrypointu) aplikace provede **fail-closed** a **nikdy nepřepne do režimu Studio**.
  - Samostatná Runtime APK zobrazuje pouze `WebView` přes dostupnou plochu se skutečnými systémovými lištami Androidu a správnými `WindowInsets` (včetně IME), bez lišt, reklam či přístupů ke klíčům Studia.

---

## 2. Offline APK Builder (`com.example.builder`)

1. **`TemplatePreflight`**:
   - Ověřuje `applicationInfo.sourceDir`. Pokud bylo Studio nainstalováno jako **split APK** (App Bundle), detekuje `splitNames`/`splitSourceDirs`, neúplný základní split odmítne a nabídne import a kryptografické ověření univerzální standalone šablony ze stejného buildu (`noBackupFilesDir/template_cache/universal_template.apk`).
2. **`AxmlEditor`**:
   - Čistě kotlinovský binární parser/rewriter `AndroidManifest.xml` (`ResXMLTree` UTF-8 i UTF-16LE string pool, `RES_XML_RESOURCE_MAP_TYPE`).
   - Před přepsáním atributu `package` plně kvalifikuje třídy aktivit/providerů (`com.example.MainActivity`), upraví `label`, `versionCode`, `versionName`, `screenOrientation`, `usesCleartextTraffic`, nastaví dynamickou autoritu `FileProvider` (`${targetPackage}.fileprovider`), nastaví `debuggable="false"`, přidá pouze konfigurovaná oprávnění a spolehlivě odebere `android.permission.REQUEST_INSTALL_PACKAGES`.
3. **`IconGenerator`**:
   - Generuje adaptivní vrstvy (`ic_launcher_bg_bitmap.png`, `ic_launcher_fg_bitmap.png`) i legacy čtvercové/kruhové mipmap PNG (5 presetů + vlastní PNG vybrané přes `ActivityResultContracts.PickVisualMedia` bez oprávnění ke čtení úložiště).
4. **`ApkZipAligner`**:
   - Deterministický ZIP writer bez duplicitních záznamů, odstraňující cizí podpisové soubory (`META-INF/*.SF`, `.RSA`, `.MF`) a Studio dokumentaci (`assets/studio_docs/`), s 4B / 4096B zarovnáním nekomprimovaných entries (`resources.arsc`, média).
5. **`ApkSigningManager` & `KeyVaultManager`**:
   - Generuje `RSA_2048` a `ECDSA_P256` PKCS12 klíče přes BouncyCastle, ukládá je zašifrované v `noBackupFilesDir/keystore_vault/` (`AndroidKeyStore` AES-GCM wrapping) a podepisuje výsledná APK pomocí Google `apksig` (`v1 + v2 + v3`).
   - Podporuje přenosnou zálohu klíče zašifrovanou heslem uživatele (`.studiokey`, PBKDF2WithHmacSHA256 + AES-GCM) a aktualizaci existující aplikace při zachování stejného klíče a vyššího `versionCode`.

---

## 3. Android Bridge SDK `1.0.0` (`com.example.bridge`)

Normativní kontrakt je v `app/src/main/assets/studio_docs/03_ANDROID_BRIDGE_SDK.md` a z něj odvozené veřejné artefakty jsou:
- `app/src/main/assets/bridge/android-bridge.js`
- `app/src/main/assets/bridge/android-bridge.d.ts`

### Bezpečnostní model Bridge
- Transport výhradně přes `WebViewCompat.addWebMessageListener` (žádné `addJavascriptInterface`, žádné `eval`), se zamčenou kontrolou `isMainFrame && sourceOrigin == "https://appassets.androidplatform.net"`.
- Vzdálený URL režim (`REMOTE_URL`) má Bridge natvrdo vypnutý a nenačítá lokální assety.
- Nativní vynucení oprávnění pro každý z 13 modulů (`files`, `permissions`, `haptics`, `clipboard`, `http`, `device`, `systemUI`, `app`, `share`, `preferences`, `dialog`, `screen`, `events`) v `BridgeDispatcher`.
- `files`: ochrana proti symlinkům, `..` traversal úniku mimo povolené kořeny, Zip Slip, Zip Bomb, znepřístupnění interních dat Studia (`keystore_vault`, `studio_store`), 1 MiB limit pro přenosy textu/Base64 v JS paměti a nativní potvrzovací dialogy před nevratným smazáním/přepsáním.
- `http`: povinný seznam povolených hostů, výchozí zákaz nešifrovaného HTTP a SSRF ochrana proti privátním/lokálním IP rozsahům (`127.0.0.0/8`, `10.0.0.0/8`, `192.168.0.0/16`, `100.64.0.0/10`, link-local) bez výslovného opt-in.

---

## 4. Matice ověření (`PASS` / `FAIL` / `NEPROVEDENO`)

| Kontrola / Test | Stav | Důkaz / Poznámka |
| --- | --- | --- |
| Sestavení Studio Debug APK (`./gradlew :app:assembleDebug` / `compile_applet`) | **PASS** | APK `app/build/outputs/apk/debug/app-debug.apk` sestaveno bez chyb. |
| Jednotkové testy AXML, ZipAlign, Signing, RuntimeConfig, Preferences, SDK parity, HTTP SSRF (`ApkBuilderPocUnitTest`, `BridgeAndBuilderUnitTest`, `ExampleUnitTest`) | **PASS** | Všechny testy prošly přes `./gradlew :app:testDebugUnitTest --tests ...` (včetně generování 2 odlišných APK `com.offline.test.alpha` a `com.offline.test.beta`, update `alpha v2`, kontroly manifestu a podpisu). |
| Externí kontrola vygenerovaného APK nástroji Android SDK (`apksigner verify --min-sdk-version 30`, `zipalign -c -p 4`, `aapt2 dump badging`) | **PASS** | Ověřeno přímo z unit testu proti hostitelským build-tools `36.0.0`; `REQUEST_INSTALL_PACKAGES` je z exportovaného APK odstraněno. |
| Robolectric testy (`ExampleRobolectricTest`) | **NEPROVEDENO** | Blokováno síťovým omezením prostředí (Maven Central vrací HTTP 429 / chybu při stahování `android-all-instrumented` jaru). |
| Instrumentované testy, reálná instalace A/B APK a testy na fyzickém zařízení (režim Letadlo, Split APK, All-Files, SAF na SD/USB, vibrátor, gesto/3-tlačítková navigace) | **NEPROVEDENO** | Prostředí nemá připojený emulátor ani `adb` (viz postup ověření na telefonu níže). |

---

## 5. Postup ručního ověření na fyzickém telefonu (Android 11+)

1. **Instalace Studia**: Nainstalujte sestavené `app-debug.apk` na telefon Android 11+ a spusťte `HTML APK Studio`.
2. **Režim Letadlo & sestavení dvou nezávislých APK (A a B)**:
   - Zapněte na telefonu režim Letadlo.
   - Otevřete ukázku *Offline poznámky & web*, zkontrolujte unikátní `packageName` (`com.htmlstudio.sample.notes`), sestavte APK a klepněte na **Instalovat**.
   - Otevřete ukázku *Správce souborů (SDK 1.0)*, sestavte druhé APK (`com.htmlstudio.sample.files`) a nainstalujte je vedle prvního.
   - Ověřte, že obě aplikace mají vlastní ikonu na ploše, běží samostatně bez lišty Studia a po **odinstalování HTML APK Studia** nadále fungují.
3. **Aktualizace se stejným podpisem a odlišným podpisem**:
   - U jednoho projektu zvyšte `versionCode` na `2`, sestavte APK stejným klíčem a nainstalujte jako aktualizaci (data v `localStorage` a `preferences` musí zůstat zachována).
   - Změňte podpisový klíč a pokuste se o instalaci stejného `packageName`: Studio předem varuje a systém Android odmítne nekompatibilní podpis bez přepsání cizích dat.
4. **Reálný správce souborů**:
   - Ve nainstalovaném *Správci souborů* klepněte na **All files**, povolte přístup v nastavení Androidu a po návratu ověřte výpis `/storage/emulated/0`, vytváření/přejmenování/mazání s potvrzením, stránkování velkých složek, vyhledávání, ZIP/Unzip s progress barem a tlačítkem **Stop**, a **+ SAF složka** pro SD kartu/složky s omezeným přístupem.
5. **Režim URL a izolace**:
   - Vytvořte *URL obal* pro `https://example.com` a ověřte, že `window.AndroidBridge` je ve výsledné aplikaci `undefined`.
6. **Split APK simulace**:
   - Pokud Studio nainstalujete přes App Bundle split, karta *Offline APK Builder* nahlásí `SPLIT APK` a vyžádá si import univerzálního `.apk` ze stejného buildu přes tlačítko **Importovat univerzální šablonu (.apk)**.
