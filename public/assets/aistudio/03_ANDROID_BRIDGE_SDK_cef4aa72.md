# HTML APK Studio — Android Bridge SDK

**Verze kontraktu:** 1.0.0 · **Platforma:** Android 11+ · **Jazyk:** JavaScript (ES2020+)

> Tento soubor je návrh normativního API pro implementaci HTML APK Studio. Není dokladem existujícího otestovaného SDK. Po vytvoření Studia ověř verzi a skutečné capabilities, používej export dokumentace z funkčního buildu. Všechny níže uvedené metody jsou závazné pro implementaci 1.0; podpora konkrétního zařízení a oprávnění se může lišit.

## 1. Instrukce pro AI vytvářející HTML aplikaci

Pokud dostaneš tento soubor společně se zadáním HTML aplikace, vytvoř skutečný statický HTML/CSS/JavaScript projekt pro Android WebView. Používej výhradně níže popsané metody `window.AndroidBridge`. Nevymýšlej další metody ani parametry. Nepoužívej Cordova, Capacitor, Node.js, Electron, desktopový filesystem, neexistující nativní API ani externí JS CDN. Veškeré HTML, CSS, JS, fonty a obrázky ulož lokálně; projekt musí být připravený ke spuštění bez dodatečného buildu. Pro jednosouborové zadání dej CSS i vlastní JS do `index.html`. SDK dodá Studio automaticky. V prohlížeči bez SDK vysvětli omezení, nesimuluj úspěšné nativní operace. Používej `async/await`, `try/catch`, capabilities a permission checks. Navrhni dotykové mobilní UI, podporu světlého/tmavého režimu, přístupnost, dlouhé názvy souborů a klávesnici. Nevytvářej falešný systémový status bar ani navigační tlačítka. Přidej seznam modulů a oprávnění, které má uživatel zapnout ve Studiu. Nežádej široká oprávnění, pokud postačuje SAF.

## 2. Struktura projektu a spuštění

```text
index.html
styles.css       # volitelné
app.js           # volitelné
images/          # volitelné
fonts/           # volitelné
```

Importuj jeden HTML nebo ZIP s webovým projektem. Vstupní soubor default `index.html`. Názvy `android-bridge.js` a `android-bridge.d.ts` jsou rezervované: první dodá Studio jako lokální SDK asset, druhý je pouze pro vývoj. Studio musí zajistit načtení SDK před kódem klienta; případný opakovaný import je idempotentní. HTML je načteno z `https://appassets.androidplatform.net/assets/www/`. Používej relativní odkazy. Nelze načítat libovolnou lokální cestu do `<img>` přes `file://`; viz `files.getThumbnail`, `files.getContentUrl`. V privilegovaném projektu nepoužívej vzdálené skripty, iframe, `eval`, `new Function`, externí navigaci nebo nesanitizované HTML z nedůvěryhodných zdrojů. Data z HTTP vykresluj jako text nebo bezpečně zpracované struktury.

```html
<!doctype html>
<html lang="cs">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>Moje aplikace</title>
  <style>
    :root { color-scheme: light dark; font-family: system-ui, sans-serif; }
    * { box-sizing: border-box; }
    body { margin: 0; min-height: 100dvh; padding: 16px; }
    button { min-height: 48px; font: inherit; }
    pre { white-space: pre-wrap; overflow-wrap: anywhere; }
  </style>
</head>
<body>
  <button id="info">Informace o telefonu</button><pre id="out"></pre>
  <script>
    const out = document.querySelector('#out');
    document.querySelector('#info').onclick = async () => {
      try {
        if (!window.AndroidBridge) throw new Error('Spusť aplikaci v HTML APK Studio runtime.');
        await AndroidBridge.ready();
        const caps = await AndroidBridge.device.getCapabilities();
        if (!caps.modules.device) throw new Error('Zapni modul Device.');
        out.textContent = JSON.stringify(await AndroidBridge.device.getInfo(), null, 2);
      } catch (e) { out.textContent = `${e.code || 'ERROR'}: ${e.message}`; }
    };
  </script>
</body>
</html>
```

## 3. Obecný kontrakt

### Inicializace a typy

`AndroidBridge.ready(): Promise<{apiVersion:string, mode:'runtime'|'preview', modules:Record<string,boolean>}>` — vyřeší se po handshake; při nekompatibilním WebView odmítne Promise. `AndroidBridge.apiVersion` je řetězec dostupný po handshake. Veškeré metody v tabulkách jsou asynchronní (vracejí `Promise<T>`); výjimkou jsou `events.on` a `events.off`, které pracují synchronně s odběry. V tabulkách je uvedeno `T`, nikoliv opakovaně `Promise<T>`. Nepovinné parametry označujeme `?`.

- `Ref = string`: absolutní kanonická cesta v povoleném kořeni (např. `/storage/emulated/0/Download/test.txt`), nebo `content://` URI s platným SAF oprávněním. Nikdy nemíchej tyto formáty ani neskládej SAF URI ručně. Nehádej cestu k SD kartě: použij `files.getRoots()`.
- `Bytes = string`: standardní Base64 bez prefixu `data:`. Max. 1 MiB dekódovaných dat na jedno čtení/zápis; větší soubory přenášej přes nativní copy/move/download nebo po částech. Offset a velikosti jsou nezáporná celá čísla v bajtech.
- `Page<T> = {items:T[], nextCursor:string|null}`: kurzor je neprůhledný; při neplatnosti nebo změně adresáře opakuj výpis od začátku.
- `Op = {operationId:string}`: dlouhotrvající práce se vrací až po dokončení; pro sledování/zrušení můžeš předat vlastní unikátní `operationId`, např. `crypto.randomUUID()`. Události mají stejné ID. ID je jedinečné po dobu životnosti runtime.
- `Conflict = 'error'|'overwrite'|'rename'`; výchozí `error`. Přepsání vyžaduje potvrzení nativního dialogu. `rename` vytvoří nepoužitý název a vrátí skutečný `ref`.
- `Json = null | boolean | number | string | Json[] | {[key:string]:Json}`. Časové údaje jsou epoch ms UTC, není-li uvedeno jinak. Všechny návratové objekty jsou JSON serializovatelné.
- `FileEntry = {ref:Ref, parentRef:Ref|null, name:string, kind:'file'|'directory', size:number|null, modifiedAt:number|null, mimeType:string|null, hidden:boolean, readable:boolean, writable:boolean}`. Neznámé hodnoty jsou `null`, nikoli vymyšlené údaje. `ref` je identifikátor vrácený API, nemusí být filesystem path.
- `Root = {ref:Ref, name:string, kind:'app'|'shared'|'sd'|'usb'|'saf', readable:boolean, writable:boolean}`.
- `StorageInfo = {totalBytes:number|null, freeBytes:number|null, availableBytes:number|null}`.
- `ListOptions = {cursor?:string, limit?:number, includeHidden?:boolean, sort?:'name'|'size'|'modified', descending?:boolean}`; default limit 100 (1–500), includeHidden false, sort name, descending false. Složky před soubory.
- `TransferOptions = {conflict?:Conflict, operationId?:string}`. Pro rekurzivní operace podporuj adresáře; ochrana proti cyklům; nepovoluj kopírování složky do vlastního potomka.
- `TransferResult = {ref:Ref, bytes:number, entries:number, operationId:string}`. Při přesunu mezi storage použij copy + ověření + delete; pokud selže odstranění, vrať chybu `PARTIAL_FAILURE` s detaily, nikoliv úspěch.

### Chyby

Odmítnutá Promise obsahuje `Error` s `code`, `message` a volitelným `details:Json`. Metody nevracejí falešné prázdné výsledky, pokud operace selže.

| Kód | Význam |
|---|---|
| `NOT_READY` | SDK není inicializované |
| `NOT_SUPPORTED` | Zařízení, provider nebo verze funkci nepodporují |
| `MODULE_DISABLED` | Modul vypnutý při buildu |
| `PERMISSION_DENIED` | Chybí systémové oprávnění nebo SAF grant |
| `ACCESS_DENIED` | Mimo povolený scope, chráněná cesta, blokovaná doména |
| `INVALID_ARGUMENT` | Chybné parametry, typ nebo formát |
| `NOT_FOUND` | Soubor/objekt neexistuje |
| `ALREADY_EXISTS` | Konflikt cíle |
| `NOT_DIRECTORY` / `IS_DIRECTORY` | Neočekávaný typ objektu |
| `TOO_LARGE` | Překročení limitu |
| `NO_SPACE` | Nedostatek volného místa |
| `CANCELLED` | Zrušeno uživatelem nebo voláním cancel |
| `TIMEOUT` | Vypršel čas |
| `NETWORK_ERROR` / `TLS_ERROR` | Síťová nebo TLS chyba |
| `IO_ERROR` | Selhání čtení/zápisu/provideru |
| `PARTIAL_FAILURE` | Část operace proběhla; podrobnosti a dotčené refs v `details` |
| `BUSY` | Kolize operací nebo systémový dialog již otevřen |
| `INTERNAL_ERROR` | Neočekávané interní selhání |

## 4. Permissions

Moduly `permissions` a `device.getCapabilities` jsou dostupné v každém runtime s Bridge. `getCapabilities()` je autoritativní seznam skutečných modulů. `PermissionName = 'MANAGE_EXTERNAL_STORAGE'|'INTERNET'|'VIBRATE'`. `PermissionState = {name:PermissionName, state:'granted'|'denied'|'notDeclared'|'notSupported', canRequest:boolean}`. INTERNET a VIBRATE jsou běžná manifestová oprávnění, nelze je dodatečně získat běžným dialogem. All-files je speciální Settings access. Metody nikdy nepovolují oprávnění automaticky.

| Metoda | Návrat | Popis |
|---|---|---|
| `permissions.check(name)` | `PermissionState` | Skutečný stav |
| `permissions.request(name)` | `PermissionState` | Pro all-files otevře nastavení, po návratu zkontroluje stav; ostatní pouze oznámí stav |
| `permissions.getAll()` | `PermissionState[]` | Stav všech deklarovaných typů |
| `permissions.openSettings()` | `boolean` | Otevře systémové nastavení aplikace |

```js
const p = await AndroidBridge.permissions.check('MANAGE_EXTERNAL_STORAGE');
if (p.state !== 'granted' && p.canRequest) {
  // Spouštět až po kliknutí uživatele a vysvětlení důvodu.
  const result = await AndroidBridge.permissions.request('MANAGE_EXTERNAL_STORAGE');
  if (result.state !== 'granted') console.log('Použij SAF nebo vlastní úložiště aplikace.');
}
```

## 5. Filesystem (`files`)

Zapni modul Files; pro běžný správce souborů navíc volbu All files access. Přístup k `Android/data` a `Android/obb` jiných aplikací, soukromým datům jiných aplikací a chráněným systémovým souborům zůstává omezený. Bez all-files funguje vlastní datový kořen vyhrazený SDK a uživatelsky zvolené SAF granty. SAF providery mohou některé metody (např. random access nebo rename) odmítnout; vrať `NOT_SUPPORTED`. `files.getRoots()` zobrazuje pouze povolené/viditelné kořeny. Nativní autorizace ověřuje každou operaci, i pokud HTML zná absolutní cestu. Interní data Studia a podpisové klíče nejsou souborovým API dostupné. Standardní sdílené úložiště nezahrnuje neomezený přístup k systému.

### Procházení a metadata

| Metoda | Návrat | Parametry a chování |
|---|---|---|
| `files.getRoots()` | `Root[]` | Dostupná úložiště a SAF kořeny |
| `files.list(directory, options?)` | `Page<FileEntry>` | `directory:Ref`, `options:ListOptions` |
| `files.stat(ref)` | `FileEntry` | Metadata objektu |
| `files.exists(ref)` | `boolean` | false jen pro skutečně neexistující objekt, nikoliv nepovolený přístup |
| `files.getParent(ref)` | `Ref|null` | Rodič v povoleném kořeni |
| `files.search(directory, query, options?)` | `Page<FileEntry>` | Hledání názvu bez rozlišení velikosti písmen; `{recursive?:boolean,includeHidden?:boolean,limit?:number,cursor?:string,operationId?:string}`; recursive default true, limit 100/max 500, průchod omezený a zrušitelný |
| `files.getStorageInfo(ref)` | `StorageInfo` | Kapacita příslušného svazku, null pokud nelze zjistit |
| `files.getMimeType(ref)` | `string` | Neznámé `application/octet-stream` |

### Vytváření, čtení a editace

| Metoda | Návrat | Parametry a chování |
|---|---|---|
| `files.mkdir(parent, name)` | `FileEntry` | Jedna složka; `parent:Ref`; název bez lomítek, `.` a `..` |
| `files.createFile(parent, name, mimeType?)` | `FileEntry` | Prázdný soubor, default octet-stream; existující soubor nepřepíše |
| `files.readText(ref, options?)` | `string` | UTF-8, `{maxBytes?:number}` default/max 1 MiB; chybný UTF-8 nebo větší soubor odmítni |
| `files.writeText(ref, text)` | `FileEntry` | Přepíše existující soubor UTF-8, max 1 MiB, atomicky kde to provider umožňuje; bez tichého poškození při chybě |
| `files.readBytes(ref, offset?, length?)` | `{base64:Bytes,bytesRead:number,eof:boolean}` | Default offset 0 a length 65536, max 1 MiB |
| `files.writeBytes(ref, base64, options?)` | `FileEntry` | `{offset?:number,truncate?:boolean}` default offset 0, truncate true; při truncate false přepisuje rozsah bez zkrácení |
| `files.append(ref, text)` | `FileEntry` | Připojí UTF-8 k existujícímu souboru, max 1 MiB na volání |

`writeText`, `writeBytes`, `append` zapisují jen existující soubor. Vytvoř jej přes `createFile`. Editační UI musí explicitně signalizovat uložení a potvrdit nahrazení cizího obsahu; native write operace jsou určené pro uživatelem povolený editor, nikoliv automatické hromadné přepisování.

### Přesuny, mazání a archivy

| Metoda | Návrat | Parametry a chování |
|---|---|---|
| `files.copy(source, destinationDir, options?)` | `TransferResult` | `options:TransferOptions`, cílový název odpovídá zdroji; nativní streamy |
| `files.move(source, destinationDir, options?)` | `TransferResult` | Jako copy, ale odstraní zdroj až po ověření cíle |
| `files.rename(ref, newName, options?)` | `FileEntry` | `{conflict?:Conflict}`; nový název v témže rodiči |
| `files.delete(ref, options?)` | `{deleted:boolean}` | `{recursive?:boolean,operationId?:string}`, default false; nativní potvrzení, odmítá mazání kořene; nevratné odstranění, nikoli koš |
| `files.zip(sources, destinationDir, archiveName, options?)` | `TransferResult` | `sources:Ref[]`, bezpečný název `.zip`, `TransferOptions`; nativní komprese |
| `files.unzip(archive, destinationDir, options?)` | `TransferResult` | `TransferOptions`; bezpečné rozbalení do nového podadresáře podle názvu archivu, vrací ref složky; limity a ochrana Zip Slip |
| `files.cancelOperation(operationId)` | `boolean` | true pokud bylo aktivní zrušení vyžádáno; finální Promise odmítne `CANCELLED` nebo `PARTIAL_FAILURE` |

Dlouhé operace hlásí události `operationProgress`. Při zrušení uklízej neúplné cíle a ponech zdroj; pokud to provider neumožňuje, přiznej stav `PARTIAL_FAILURE`. Zápis, přepis i rekurzivní operace nesmí utéct mimo povolené kořeny. ZIP limity implementace musí být uvedeny v capabilities.

### Systémový výběr, otevření, náhledy

| Metoda | Návrat | Parametry a chování |
|---|---|---|
| `files.pickFile(options?)` | `FileEntry[]` | `{mimeTypes?:string[],multiple?:boolean,persist?:boolean}` default `['*/*']`, false, true; systémový picker, zrušení `CANCELLED` |
| `files.pickDirectory(options?)` | `Root` | `{persist?:boolean}` default true, systémový tree picker; podle omezení OS |
| `files.releaseGrant(ref)` | `boolean` | Uvolní persistovaný SAF grant a odstraní jej z evidence |
| `files.open(ref, mimeType?)` | `boolean` | Systémový ACTION_VIEW s dočasným read grantem |
| `files.share(refs)` | `boolean` | `Ref[]`, systémové sdílení s dočasnými granty; true znamená otevření UI, nikoli že příjemce skutečně převzal soubor |
| `files.getThumbnail(ref, options?)` | `string|null` | `{width?:number,height?:number}` default 128, max 512; data URI obrázku, null pokud nepodporováno |
| `files.getContentUrl(ref)` | `string` | Krátkodobá lokální HTTPS URL pouze pro čtení konkrétního povoleného média, mapovaná nativním handlerem; neumožní přístup k jiným souborům. Podporuje range pro média, žádné spustitelné HTML/JS/SVG; platnost do revoke nebo ukončení runtime |
| `files.revokeContentUrl(url)` | `boolean` | Zneplatní URL vrácenou getContentUrl |

### Příklad: vytvoření a editace skutečného souboru

```js
await AndroidBridge.ready();
const roots = await AndroidBridge.files.getRoots();
const root = roots.find(r => r.kind === 'shared' && r.writable)
          || roots.find(r => r.kind === 'app' && r.writable);
if (!root) throw new Error('Není dostupné zapisovatelné úložiště.');
const folder = await AndroidBridge.files.mkdir(root.ref, `MojeSoubory-${Date.now()}`);
const file = await AndroidBridge.files.createFile(folder.ref, 'poznamky.txt', 'text/plain');
await AndroidBridge.files.writeText(file.ref, 'Ahoj z Androidu!');
const text = await AndroidBridge.files.readText(file.ref);
await AndroidBridge.haptics.success(); // pokud je zapnutý Haptics
console.log(text);
```

### Příklad: stránkování a nativní kopírování

```js
let cursor;
const items = [];
do {
  const page = await AndroidBridge.files.list(currentDirectory, {cursor, limit: 100, includeHidden: true});
  items.push(...page.items);
  cursor = page.nextCursor ?? undefined;
} while (cursor);
// Pro extrémně velké adresáře zobrazuj stránky postupně, neuchovávej vše v paměti.

const operationId = crypto.randomUUID();
const sub = AndroidBridge.events.on('operationProgress', e => {
  if (e.operationId === operationId) {
    console.log(e.bytesDone, e.bytesTotal);
  }
});
try {
  // V reálném UI propojit tlačítko Stop s files.cancelOperation(operationId).
  const result = await AndroidBridge.files.copy(selectedFile, destinationFolder, {operationId, conflict:'error'});
  console.log(result.ref);
} finally { AndroidBridge.events.off(sub); }
```

## 6. Haptics (`haptics`)

Vyžaduje zapnutý modul a manifest `VIBRATE`. Výsledek `true` znamená, že nativní systémový požadavek byl přijat, ne že je fyzická vibrace zaručena (zařízení a nastavení se liší).

| Metoda | Návrat | Popis |
|---|---|---|
| `haptics.isSupported()` | `boolean` | Má zařízení vibrátor |
| `haptics.vibrate(ms)` | `boolean` | Celé ms, 1–5000 |
| `haptics.pattern(timings)` | `boolean` | `number[]` střídá čekání/vibraci od čekání; bez opakování, max 32 prvků a 10000 ms celkem |
| `haptics.click()` | `boolean` | Jemná odezva |
| `haptics.success()` | `boolean` | Potvrzení |
| `haptics.error()` | `boolean` | Chyba |
| `haptics.cancel()` | `boolean` | Zastaví vibraci |

```js
await AndroidBridge.haptics.vibrate(50);
await AndroidBridge.haptics.pattern([0, 40, 80, 40]);
```

## 7. Clipboard (`clipboard`)

Systémová schránka, pouze text, maximálně 1 MiB UTF-8. Čtení jen když to OS dovolí (typicky aplikace v popředí se zaměřeným oknem); bez obcházení systémových omezení. Nečti schránku automaticky po startu.

| Metoda | Návrat |
|---|---|
| `clipboard.readText()` | `string|null` |
| `clipboard.writeText(text)` | `boolean` |
| `clipboard.hasText()` | `boolean` |
| `clipboard.clear()` | `boolean` |

```js
await AndroidBridge.clipboard.writeText(file.ref);
const text = await AndroidBridge.clipboard.readText();
```

## 8. HTTP (`http`)

Zapni HTTP modul, Internet a povolené domény. Default pouze HTTPS na schválených hostech (přesná jména); HTTP a privátní/LAN adresy explicitně zapni samostatně. Povolení platí i pro přesměrování a DNS cíle. Nativní OkHttp provádí požadavky mimo WebView CORS, ale běžné ověřování serveru, TLS a autorizaci nelze obejít. Žádné automatické sdílení WebView cookies, žádné vypínání TLS. Nepoužívej klientské APK k bezpečnému uložení tajných serverových klíčů. Soubor nahrávej pouze s informovaným souhlasem; native upload zobrazí host a soubor k potvrzení.

`HttpOptions = {headers?:Record<string,string>, body?:{type:'json'|'text'|'base64'|'form',data:Json}, timeoutMs?:number, operationId?:string, responseType?:'text'|'json'|'base64'}`. Timeout default 30000 (1000–120000 ms). `body.data` odpovídá typu (text/base64 string, form objekt string hodnot, json libovolný Json); max 1 MiB. Default responseType text. Maximální in-memory odpověď 2 MiB; pro velké soubory použij download. `HttpResponse = {status:number, ok:boolean, headers:Record<string,string[]>, url:string, data:Json}`. `ok` = HTTP 2xx; HTTP 4xx/5xx vrací odpověď s ok false, nikoli transportní výjimku. Neplatný JSON při responseType json vrátí chybu `IO_ERROR` s HTTP statusem v details.

| Metoda | Návrat |
|---|---|
| `http.request(method, url, options?)` | `HttpResponse` — GET, POST, PUT, PATCH, DELETE, HEAD |
| `http.get(url, options?)` | `HttpResponse` |
| `http.post(url, options?)` | `HttpResponse` |
| `http.put(url, options?)` | `HttpResponse` |
| `http.patch(url, options?)` | `HttpResponse` |
| `http.delete(url, options?)` | `HttpResponse` |
| `http.download(url, destinationDir, filename, options?)` | `TransferResult` — `{headers?:Record<string,string>,timeoutMs?:number,conflict?:Conflict,operationId?:string}`; GET stream, pouze úspěšná odpověď se publikuje, progress |
| `http.upload(url, file, options?)` | `HttpResponse` — POST multipart, `file:Ref`, `{fieldName?:string,fields?:Record<string,string>,headers?:Record<string,string>,timeoutMs?:number,operationId?:string,responseType?:'text'|'json'|'base64'}`; default fieldName `file`; souhlas uživatele, stream |
| `http.cancel(operationId)` | `boolean` |

```js
const r = await AndroidBridge.http.get('https://example.com/', {responseType:'text'});
if (!r.ok) throw new Error(`HTTP ${r.status}`);
console.log(r.data); // example.com musí být povolen ve Studiu

// JSON POST na vlastní schválený endpoint:
// await AndroidBridge.http.post(url, {body:{type:'json',data:{name:'test'}},responseType:'json'});
```

## 9. Device (`device`)

Pouze standardní informace bez IMEI, sériového čísla, reklamního ID nebo identifikátorů jiných aplikací. Neznámé hodnoty `null`. Informace o RAM a storage jsou aktuální momentka, ne garantovaný limit aplikace.

| Metoda | Návrat |
|---|---|
| `device.getInfo()` | `{manufacturer:string,model:string,brand:string,androidVersion:string,sdkInt:number,abis:string[]}` |
| `device.getBattery()` | `{levelPercent:number|null,charging:boolean|null,status:string|null}` |
| `device.getMemory()` | `{totalBytes:number|null,availableBytes:number|null,lowMemory:boolean}` |
| `device.getStorage()` | `StorageInfo` pro vlastní datový svazek |
| `device.getScreen()` | `{widthPx:number,heightPx:number,density:number,fontScale:number,rotation:number}`; rotace 0/90/180/270 |
| `device.getNetwork()` | `{connected:boolean,validated:boolean,transport:'wifi'|'cellular'|'ethernet'|'vpn'|'other'|'none',metered:boolean|null}`; ACCESS_NETWORK_STATE podle modulu |
| `device.getLocale()` | `{languageTag:string,locales:string[]}` |
| `device.getTimeZone()` | `{id:string,offsetMinutes:number}` |
| `device.getAppInfo()` | `{name:string,packageName:string,versionName:string,versionCode:number,apiVersion:string,mode:'runtime'|'preview'}` |
| `device.getCapabilities()` | `{apiVersion:string,mode:'runtime'|'preview',modules:Record<string,boolean>,permissions:PermissionState[],limits:{maxBinaryBytes:number,maxTextBytes:number,maxHttpResponseBytes:number,maxZipEntries:number,maxZipExpandedBytes:number},features:Record<string,boolean>}` |

`modules` používá přesná jména `files`, `permissions`, `haptics`, `clipboard`, `http`, `device`, `systemUI`, `app`, `share`, `preferences`, `dialog`, `screen`, `events`. `features` minimálně `allFiles`, `saf`, `vibration`, `webMessageListener`, `mediaRange`. Hodnota true není náhradou kontroly oprávnění.

## 10. Doplňkové nativní moduly

### SystemUI

Barvy pouze CSS hex `#RRGGBB` nebo `#RRGGBBAA`. Nastavení platí pro tuto aplikaci; kontrast a viditelnost může upravit OS. Default `edgeToEdge:false`, obsah je odsazen nativně, nepřidávej stejné insets znovu v CSS.

| Metoda | Návrat |
|---|---|
| `systemUI.setStatusBar(options)` | `boolean` — `{visible?:boolean,color?:string,darkIcons?:boolean}` |
| `systemUI.setNavigationBar(options)` | `boolean` — stejné parametry |
| `systemUI.setFullscreen(enabled)` | `boolean` — dočasně skryje systémové lišty, gesty je lze zobrazit |
| `systemUI.setEdgeToEdge(enabled)` | `boolean` |
| `systemUI.getInsets()` | `{top:number,right:number,bottom:number,left:number,imeBottom:number,edgeToEdge:boolean}` — v CSS px vzhledem k výchozímu viewportu; zoom musí být pro přesné layouty vypnutý |

### App / Screen / Share

| Metoda | Návrat |
|---|---|
| `app.getInfo()` | shodné s `device.getAppInfo()` |
| `app.exit()` | `boolean` — dokončí Activity, neukončuje proces násilně |
| `app.setBackHandler(enabled)` | `boolean` — při true nativní back pošle `back` event; při false použije historii WebView nebo běžný Android back |
| `app.defaultBack()` | `boolean` — provede standardní fallback, nevyvolá další `back` event |
| `app.openSettings()` | `boolean` — systémové nastavení vlastní aplikace |
| `screen.setOrientation(mode)` | `boolean` — `'auto'|'portrait'|'landscape'` |
| `screen.setBrightness(value)` | `boolean` — 0–1, nebo null pro systémovou hodnotu; pouze vlastní okno |
| `screen.keepAwake(enabled)` | `boolean` — pouze vlastní Activity |
| `share.text(text, title?)` | `boolean` — otevře systémový chooser |
| `share.files(refs)` | `boolean` — stejné jako files.share, vyžaduje také Files modul a granty |

### Preferences

Lokální izolované ukládání JSON v prostoru aplikace; není trezor pro tajné klíče. Klíče 1–128 znaků, max 64 KiB na hodnotu, max 2 MiB celkem. `get` vrátí `null` u chybějícího klíče, `has` je rozliší od uloženého null.

| Metoda | Návrat |
|---|---|
| `preferences.get(key)` | `Json` |
| `preferences.set(key, value)` | `boolean` |
| `preferences.has(key)` | `boolean` |
| `preferences.remove(key)` | `boolean` |
| `preferences.keys()` | `string[]` |
| `preferences.clear()` | `boolean` — pouze data tohoto modulu |

### Dialog

| Metoda | Návrat |
|---|---|
| `dialog.alert(options)` | `boolean` — `{title?:string,message:string,button?:string}` |
| `dialog.confirm(options)` | `boolean` — `{title?:string,message:string,positive?:string,negative?:string}`; true pouze potvrzení |
| `dialog.prompt(options)` | `string|null` — `{title?:string,message?:string,defaultValue?:string,positive?:string,negative?:string}`; null při zrušení |

## 11. Events

`events.on(name, callback): string` vrací ID odběru. `events.off(subscriptionId): boolean` synchronně odebere odběr. Posluchač dostává vždy jeden JSON objekt. Při zániku stránky se odběry odstraní. Chyba callbacku nesmí shodit runtime. Eventy se nesbírají na pozadí, pokud runtime neexistuje.

| Název | Payload |
|---|---|
| `operationProgress` | `{operationId:string,kind:'copy'|'move'|'zip'|'unzip'|'delete'|'search'|'download'|'upload',phase:string,bytesDone:number,bytesTotal:number|null,entriesDone:number,entriesTotal:number|null}` |
| `permissionsChanged` | `{permissions:PermissionState[]}` |
| `networkChanged` | stejný objekt jako device.getNetwork |
| `insetsChanged` | stejný objekt jako systemUI.getInsets |
| `resume` | `{at:number}` |
| `pause` | `{at:number}` |
| `back` | `{at:number}`; vyžaduje `app.setBackHandler(true)` |

```js
await AndroidBridge.app.setBackHandler(true);
const back = AndroidBridge.events.on('back', async () => {
  if (window.currentDirectory && window.parentDirectory) {
    // vlastní navigace správce souborů
    await showDirectory(window.parentDirectory);
  } else {
    await AndroidBridge.app.defaultBack();
  }
});
// Při deaktivaci obrazovky: events.off(back), app.setBackHandler(false).
```

## 12. Doporučené nastavení pro správce souborů

| Volba ve Studiu | Nastavení |
|---|---|
| HTML entrypoint | `index.html` |
| Systémový status bar a navigace | Zapnuto |
| Edge-to-edge | Vypnuto (native insets) |
| JavaScript, DOM storage | Zapnuto |
| Files, Permissions, Device, Events | Zapnuto |
| All files access | Zapnuto pouze pro plnohodnotný správce |
| SAF | Zapnuto |
| Haptics, Clipboard, App, Dialog, Share, Preferences | Podle potřeby |
| HTTP / Internet | Vypnuto, pokud jen lokální správce; jinak zapnout a určit hosty |
| Vzdálený web | Vypnuto |
| Orientace | Auto |

Doporučená logika: po startu `ready()` → `getCapabilities()` → zobrazení stavu oprávnění → uživatelské tlačítko pro all-files nebo SAF → `getRoots()` → stránkovaný `list()` → práce s `ref` z API. Historii adresářů drž jako refs. Zobraz skryté soubory na přepínač. Přesouvej a kopíruj nativně, po operaci obnov výpis. Při výběru ZIP použij bezpečné rozbalení. Mazání vždy potvrď; nativní API rovněž vyžaduje potvrzení. Pro správu velkých souborů používej progress/cancel a nečti je celé do JS. Pro textový editor načítej jen vhodně malé soubory a používej `textContent`/`textarea.value`, nikdy nezpracované `innerHTML`.

## 13. Implementační kontrakt pro vývojáře Studia

Interní transport není veřejným API HTML aplikací. Použij JSON RPC ve tvaru request `{id:string,method:string,args:Json[]}`, response `{id:string,ok:true,result:Json}` nebo `{id:string,ok:false,error:{code:string,message:string,details?:Json}}`, event `{event:string,data:Json}`. `android-bridge.js` zabalí `postMessage` transport do Promise, spravuje pending ID, vyčistí je při zániku WebView a koreluje odpovědi. Native dispatch explicitní whitelist metod, žádná reflexe umožňující libovolná volání. Ověřit origin i main frame a autorizaci na každé zprávě. Dlouhé operace mimo UI thread. Synchronní event registrace pouze v JS; nativní události se zasílají bezpečným kanálem. Přiměřené limity JSON zpráv a concurrent operací, odmítnutí duplicity operationId. Všechny uvedené metody musí mít odpovídající TypeScript deklaraci a integrační test. Na úspěšnou operaci odpovídej skutečnými hodnotami, ne dummy daty. U neexistujícího WebViewFeature neaktivuj méně bezpečný bridge. Preview má vlastní scope, žádná signing data ani neomezený výchozí přístup k telefonu. APK runtime má data oddělená vlastním Android sandboxem.

## 14. Ověření a reference

Po implementaci přilož export skutečného SDK ze Studia ke každému dalšímu zadání pro AI, pokud se verze nebo kontrakt změnil. Před nasazením aplikace otestuj odpovídající metody na fyzickém Androidu. Získání all-files neznamená root; publikování v Google Play podléhá zvláštním pravidlům pro citlivá oprávnění. Platný podpis sám o sobě nezaručuje povolení instalace na každém zařízení.

Oficiální dokumentace použitá pro návrh:
- https://ai.google.dev/gemini-api/docs/aistudio-android
- https://developer.android.com/training/data-storage/manage-all-files
- https://developer.android.com/develop/ui/views/layout/webapps/native-api-access-jsbridge
- https://developer.android.com/develop/ui/views/layout/webapps/load-local-content
- https://developer.android.com/reference/androidx/webkit/WebViewCompat
- https://developer.android.com/tools/apksigner
- https://developer.android.com/tools/zipalign
