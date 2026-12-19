# nosql-sok – användarmanual

Ett kommandoradsprogram i Java som läser in textdokument (.txt och .md) i MongoDB och låter dig söka i dem på tre sätt:

- **Fulltextsökning** hittar texter där orden står, även i böjd form ("kanalerna" hittar "kanaler").
- **Vektorsökning** hittar texter med liknande innebörd, även när orden skiljer sig ("stad byggd på vatten" hittar Venedig).
- **Hybridsökning** kombinerar de båda.

Redis används som cache, så att en fråga som redan ställts besvaras direkt, och för räknare och sökhistorik. Vektorerna skapas av en lokal AI-modell (`bge-m3`) som körs i Ollama. Ingenting skickas till internet och ingen API-nyckel behövs.

Kunskapsbasen består av texter om 15 städer i `dokument/stader/`.

---

## Innehåll

1. [Krav](#1-krav)
2. [Installation första gången](#2-installation-första-gången)
3. [Starta programmet](#3-starta-programmet)
4. [Kommandon](#4-kommandon)
5. [Förslag på arbetsgång och demo](#5-förslag-på-arbetsgång-och-demo)
6. [Dokumenten och kantfallen](#6-dokumenten-och-kantfallen)
7. [Inställningar i .env](#7-inställningar-i-env)
8. [Så fungerar programmet](#8-så-fungerar-programmet)
9. [Säkerhet och felhantering](#9-säkerhet-och-felhantering)
10. [Motivering av våra val](#10-motivering-av-våra-val)
11. [Tester](#11-tester)
12. [Felsökning](#12-felsökning)
13. [Arbeta i Git](#13-arbeta-i-git)

---

## 1. Krav

- **Java 21** eller senare
- **IntelliJ IDEA**, som har Maven inbyggt. Maven behöver inte installeras separat.
- **Docker Desktop**, som kör MongoDB, Redis och Ollama
- Cirka **4 GB ledigt diskutrymme**, främst för AI-modellen

---

## 2. Installation första gången

Gör stegen **i den här ordningen**. Steg 2 måste vara klart innan steg 3, annars skapas MongoDB utan användare och inloggningen misslyckas (se [Felsökning](#12-felsökning)).

**Steg 1. Klona projektet**
```powershell
git clone https://github.com/ithsjava26/DB-Grupp-2.git
cd DB-Grupp-2
```

**Steg 2. Skapa din egen inställningsfil**
```powershell
copy .env.example .env
```
Öppna `.env` och byt `MONGO_PASSWORD=byt-mig` mot ett eget lösenord. Filen `.env` checkas aldrig in i Git. Programmet varnar om exempellösenordet fortfarande används. Undvik tecknen `$ " ' \ #` och backtick, och mellanslag först eller sist: Docker Compose tolkar dem annorlunda än programmet, så programmet stoppar sådana lösenord med ett felmeddelande.

**Steg 3. Starta MongoDB, Redis och Ollama**
```powershell
docker compose up -d
```
Vänta tills MongoDB är klar. Kontrollera med:
```powershell
docker compose ps
```
MongoDB ska visa `(healthy)`. Det tar ungefär en halv minut första gången.

**Steg 4. Ladda ner AI-modellen** (görs en gång, cirka 1,2 GB)
```powershell
docker compose exec ollama ollama pull bge-m3
```

**Steg 5. Öppna projektet i IntelliJ**
Välj **File → Open** och välj projektmappen. Vänta tills IntelliJ har laddat ner alla bibliotek (förloppet syns längst ner till höger).

**Steg 6. Kontrollera att allt fungerar**
Starta programmet (se nästa avsnitt) och skriv `check`. Du ska få tre gröna rader:
```
[OK]  MongoDB 8.x.x (databas 'nosqlsok')
[OK]  Redis svarar PONG
[OK]  Ollama bge-m3 ger vektorer med 1024 dimensioner
```

**Steg 7. Läs in dokumenten**
```
import dokument/stader
import dokument/kantfall
```

Nu är programmet klart att använda.

---

## 3. Starta programmet

Öppna `src/main/java/se/grupp/nosqlsok/App.java` i IntelliJ och klicka på den gröna pilen vid `main`. Menyn visas direkt:

```
========================================================
                      NOSQL-SÖK
========================================================
Dokument
  import <sökväg>     Läs in en fil eller mapp (.txt, .md)
  list                Visa inlästa dokument
  show <filnamn>      Visa ett dokument i sin helhet
  reset               Ta bort alla dokument

Sökning
  search <ord>        Fulltext – exakta ord
  vsearch <fråga>     Vektor – liknande innebörd
  hsearch <fråga>     Hybrid – fulltext och vektor tillsammans

Redis
  history             Senaste sökningarna
  stats               Räknare och statistik
  cache               Vad som ligger i cachen
  cache clear         Töm cachen

System
  check               Status för MongoDB, Redis och Ollama
  help                Visa menyn
  exit                Avsluta
========================================================
>
```

Skriv ett kommando efter `>` och tryck Enter. Tecknet `>` skriver du inte själv. Skriv `help` för att se menyn igen.

Avsluta med `exit`, eller med den röda fyrkanten i IntelliJ.

**Kom ihåg:** MongoDB måste vara igång när programmet startar. Redis och Ollama kan startas efteråt. Om du ändrar något i `.env` måste programmet startas om.

---

## 4. Kommandon

Stora och små bokstäver spelar ingen roll i frågorna, och skiljetecken på slutet tas bort. `Var kan man se norrsken?` och `var kan man se norrsken` räknas alltså som samma fråga.

Ett fel i ett kommando stänger aldrig programmet. Du får ett meddelande om vad som gick fel och kan fortsätta.

### Dokument

#### `import <sökväg>`

Läser in en enskild fil eller alla filer i en mapp, inklusive undermappar. Sökvägen anges relativt projektmappen. En punkt skrivs ut för varje färdig chunk, så att det syns att programmet arbetar.

```
> import dokument/stader
Läser 15 filer i dokument/stader …
[NY]          amsterdam.txt – 1 chunks . klar
[NY]          carcassonne.txt – 1 chunks . klar
...
[NY]          rom.md – 4 chunks .... klar
Klart: 15 nya, 0 uppdaterade, 0 oförändrade, 0 dubbletter, 0 överhoppade, 0 fel. 25 chunks sparade.
```

För varje fil räknas en SHA-256-hash av innehållet, ett slags fingeravtryck. Med hjälp av den får varje fil ett av följande utfall:

| Utfall | Betyder |
|---|---|
| `[NY]` | Filen har inte importerats förut. Den sparas, delas upp i chunks och får vektorer. |
| `[OFÖRÄNDRAD]` | Filen är redan importerad, med samma innehåll och samma AI-modell. Inget görs. |
| `[UPPDATERAD]` | Filen är redan importerad men innehållet, eller AI-modellen i `.env`, har ändrats. Chunks och vektorer skapas om. |
| `[DUBBLETT]` | En annan fil med exakt samma innehåll är redan importerad. Filen hoppas över. |
| `[HOPPAR ÖVER]` | Filen är tom, större än 5 MB, en symbolisk länk, eller har ett format som inte stöds (allt utom .txt och .md). |
| `[FEL]` | Sökvägen finns inte, eller filen kunde inte läsas. |

Kör du samma import igen blir alla filer `[OFÖRÄNDRAD]` på någon sekund. Efter en import som ändrar databasen töms cachade sökresultat automatiskt, så att sökningar aldrig visar gammal information.

#### `list`

Visar alla inlästa dokument med antal chunks och när de senast uppdaterades.

```
> list
Dokument                          Chunks   Uppdaterad
--------------------------------------------------------
kantfall/andras-under-demo.md          1   2026-12-17 09:12
stader/amsterdam.txt                   1   2026-12-17 09:10
stader/carcassonne.txt                 1   2026-12-17 09:10
...
--------------------------------------------------------
16 dokument, 26 chunks
```

#### `show <filnamn>`

Visar ett dokument i sin helhet. Filändelsen kan utelämnas, och stora och små bokstäver spelar ingen roll: `show rom`, `show Rom.md` och `show ROM` visar samma fil. Finns flera filer med samma namn i olika mappar visas en numrerad lista, och du väljer vilken som ska visas.

```
> show marrakech
========================================================
stader/marrakech.txt
========================================================
Marrakech

Marrakech ligger i Marocko i Nordafrika, vid foten av Atlasbergen …
--------------------------------------------------------
242 ord, 2 chunks, importerad 2026-12-17 09:10, uppdaterad 2026-12-17 09:10
SHA-256: 3f2a…
```

Bra för att förklara *varför* en sökträff kom: titta i texten och se var orden står.

#### `reset`

Tar bort alla dokument och chunks ur MongoDB och tömmer cachade sökresultat. Programmet frågar efter bekräftelse (`ja`).

**Använd när** du har ändrat chunkstorleken i `.env`, eller flyttat eller bytt namn på dokumentmappen. Annars känns filerna igen på sin hash och hoppas över.

### Sökning

#### `search <ord>`

Fulltextsökning med svensk ordstamning. Hittar texter där orden står, även i böjd form. Visar upp till 5 träffar med filnamn, chunk, poäng och ett utdrag runt sökordet.

```
> search kanalerna
── FULLTEXT: kanalerna
[CACHE MISS] 63 ms – från MongoDB
1. venedig.md (chunk 0)  textScore 0.889
   …knappt fyra kilometer lång. Den mest kända bron över kanalen är Rialtobron…
2. amsterdam.txt (chunk 0)  textScore 0.764
   …Staden är känd för sina kanaler, grachten. Den halvcirkelformade kanalringen…
3. carcassonne.txt (chunk 0)  textScore 0.505
   …genom staden går även Canal du Midi, en kanal från 1600-talet…
   Hela texten: show <filnamn>
```

**Bäst när** ett ovanligt ord står exakt i texten, till exempel `norrsken`, `Rialtobron` eller `Michelangelo`.

#### `vsearch <fråga>`

Vektorsökning. Frågan görs om till en vektor av AI-modellen och jämförs med alla chunks. Hittar texter med liknande *innebörd*, även när orden skiljer sig. Visar upp till 3 träffar.

```
> vsearch stad byggd på vatten med många broar
── VEKTOR: stad byggd på vatten med många broar
[CACHE MISS] 111 ms – från MongoDB
1. venedig.md (chunk 0)  likhet 0.807
2. stockholm.md (chunk 0)  likhet 0.806
3. amsterdam.txt (chunk 0)  likhet 0.788
```

**Likhet** är ett tal mellan 0 och 1. Träffar under `VECTOR_MIN_SCORE` i `.env` visas inte. Poängen visar främst *ordningen*: rätt text hamnar normalt först, men även en svag träff kan få ganska hög poäng.

Första `vsearch` efter `reset` eller i en ny databas skapar ett vektorindex och kan ta upp till en minut.

#### `hsearch <fråga>`

Hybridsökning. Kör både fulltext och vektorsökning och slår ihop resultaten efter *placering* med metoden Reciprocal Rank Fusion. En text som hamnar högt i båda listorna vinner. Varje träff visar var den kom ifrån.

```
> hsearch var kan man se norrsken
── HYBRID: var kan man se norrsken
[CACHE MISS] 188 ms – från MongoDB, frågevektor från Redis
1. tromso.txt (chunk 0)  hybridpoäng 1.000
   [fulltext 1, vektor 1] …en av de mest populära platserna i världen för att se norrsken…
2. kiruna.md (chunk 1)  hybridpoäng 0.984
   [fulltext 2, vektor 2] …en av de bästa platserna i världen för att se norrsken…
```

`[fulltext 1, vektor 1]` betyder att texten kom på första plats i båda sökningarna.

#### Vilken sökning ska jag välja?

| Fråga | `search` | `vsearch` | `hsearch` |
|---|---|---|---|
| `norrsken` | ✔ Tromsø, Kiruna, Reykjavik | – | – |
| `var kan man se norrsken` | – | ✔ Tromsø, Kiruna | ✔ Tromsø, Kiruna |
| `stad byggd på vatten med många broar` | inga bra träffar | ✔ Venedig, Stockholm, Amsterdam | – |
| `varm stad nära öken` | – | ✔ Marrakech först | beror på texten, se [Motivering](#10-motivering-av-våra-val) |

Ingen sökmetod är bäst för alla frågor. Det är därför programmet har alla tre.

#### Första raden: varifrån kom svaret?

| Rad | Betyder |
|---|---|
| `[CACHE MISS] 111 ms – från MongoDB` | Frågan fanns inte i cachen. Programmet sökte i MongoDB och sparade svaret i Redis. |
| `[CACHE HIT]  3 ms – från Redis, giltig 228 s till` | Samma fråga ställdes nyligen. Svaret kom direkt från Redis och finns kvar i 228 sekunder till. |
| `…, frågevektor från Redis` | Resultatet hade gått ut, men frågans vektor fanns kvar i 24 timmar. AI-modellen behövde inte anropas. |
| `[UTAN CACHE] 70 ms – från MongoDB, Redis svarar inte` | Redis är nere. Sökningen fungerar ändå, direkt mot MongoDB, men utan cache och historik. |

Ställ samma fråga två gånger i rad för att se skillnaden.

### Redis

#### `history`

Visar de 10 senaste sökningarna, med den nyaste först. Redis sparar de 20 senaste.

```
> history
Senaste sökningarna (nyaste först):
  1. 2026-12-17 09:20:31  search: norrsken
  2. 2026-12-17 09:19:50  vsearch: var kan man se norrsken
```

#### `stats`

Visar vad som finns i databasen och räknarna i Redis. Exempel:

```
> stats
MongoDB (just nu):
  dokument:              16
  chunks:                26
Redis-räknare (sedan start):
  importerade dokument:  16
  importerade chunks:    26
  fulltextsökningar:     5
  vektorsökningar:       4
  hybridsökningar:       2
  cache: 3 träffar, 8 missar (27 % träffar)
```

Avsnittet **MongoDB** visar vad som finns i databasen *just nu*. **Redis-räknarna** räknar allt som hänt och lever kvar även efter `reset`.

#### `cache` och `cache clear`

`cache` visar vad som ligger i cachen just nu:

```
> cache
Cachade sökresultat:   4 (fulltext 2, vektor 1, hybrid 1)
Cachade frågevektorer: 3
Livslängd (TTL):       sökresultat 300 s, frågevektorer 24 h
  cache: 3 träffar, 8 missar (27 % träffar)
```

`cache clear` tömmer både sökresultat och frågevektorer. Nästa sökning går då garanterat mot MongoDB och AI-modellen. Räknare och historik påverkas inte.

### System

#### `check`

Kontrollerar att alla tre tjänsterna svarar. Kör det först om något verkar fel.

---

## 5. Förslag på arbetsgång och demo

**Förbered** så att första sökningen garanterat blir en cachemiss:
```
check
cache clear
list
```

**Demo:**
```
search kanalerna
search kanalerna
vsearch stad byggd på vatten med många broar
show venedig
vsearch var målade en konstnär ett berömt tak
hsearch var kan man se norrsken
history
stats
cache
```

**Visa att ändrade filer upptäcks:**
1. Öppna `dokument/kantfall/andras-under-demo.md` och ändra den sista raden.
2. Kör `import dokument/kantfall/andras-under-demo.md`. Filen ska visas som `[UPPDATERAD]`.

**Visa att programmet klarar sig utan Redis:**
1. Kör `docker compose stop redis` i en terminal.
2. Sök med `search norrsken`. Svaret visas med `[UTAN CACHE]`.
3. Kör `docker compose start redis` och sök igen. Nu används cachen igen.

---

## 6. Dokumenten och kantfallen

```
dokument/
  stader/     15 städer – kunskapsbasen
  kantfall/   filer som visar felhanteringen
```

**Städerna** är grupperade efter tema, så att vektorsökningen har något att visa:

| Tema | Städer |
|---|---|
| Vatten och kanaler | Stockholm, Venedig, Amsterdam |
| Kallt och norrut | Kiruna, Reykjavik, Tromsø |
| Medeltid och murar | Visby, Dubrovnik, Carcassonne |
| Storstad och teknik | Tokyo, New York, Seoul |
| Värme, historia, höjd | Marrakech, Rom, La Paz |

**Kantfallen** visar felhanteringen:

| Fil | Förväntat utfall |
|---|---|
| `tom.txt` | `[HOPPAR ÖVER]` – filen är tom |
| `bild.png` | `[HOPPAR ÖVER]` – formatet stöds inte |
| `reykjavik-kopia.txt` | `[DUBBLETT]` – samma innehåll som `stader/reykjavik.txt` |
| `andras-under-demo.md` | `[NY]` första gången, `[UPPDATERAD]` efter att du ändrat i den |

Importera alltid `stader` före `kantfall`, annars finns inget original att jämföra kopian med. **Ändrar ni i `reykjavik.txt` måste kopian ändras likadant**, annars blir den `[NY]` i stället för `[DUBBLETT]`.

**Egna dokument:** spara dem som .txt eller .md med UTF-8-kodning i `dokument/stader/` och kör `import dokument/stader`. Låt varje stad täcka samma ämnen – läge och landskap, klimat, historia, sevärdheter, mat och kommunikationer – så blir sökningen bättre på alla frågor och inte bara på de man testat.

---

## 7. Inställningar i .env

| Inställning | Standard | Betydelse |
|---|---|---|
| `MONGO_USER`, `MONGO_PASSWORD` | – (måste anges) | Inloggning till MongoDB. Sätts när containern skapas första gången. |
| `MONGO_HOST`, `MONGO_PORT` | `localhost`, `27017` | Var MongoDB finns |
| `MONGO_DATABASE` | `nosqlsok` | Databasens namn |
| `REDIS_HOST`, `REDIS_PORT` | `localhost`, `6379` | Var Redis finns |
| `REDIS_PASSWORD` | tomt | Valfritt lösenord till Redis. Tomt för lokal utveckling. Sätts det måste Redis-servern också kräva samma lösenord, se avsnittet Säkerhet. |
| `OLLAMA_URL` | `http://localhost:11434` | Var Ollama finns |
| `EMBEDDING_MODEL` | `bge-m3` | AI-modellen som skapar vektorer. Flerspråkig, klarar svenska. |
| `CACHE_TTL_SECONDS` | `300` | Hur länge sökresultat ligger kvar i Redis (1–86 400 sekunder) |
| `CHUNK_MAX_WORDS` | `220` | Max antal ord per chunk (20–2 000) |
| `CHUNK_OVERLAP_WORDS` | `30` | Antal ord som upprepas i början av nästa chunk. Måste vara mindre än `CHUNK_MAX_WORDS`. |
| `VECTOR_MIN_SCORE` | `0.75` i exemplet | Lägsta likhet (0–1) för att en träff ska visas med `vsearch`. `0` stänger av filtret. Skriv med punkt, inte komma. |

Alla värden kontrolleras när programmet startar. Ett felaktigt värde ger ett meddelande som säger exakt vilken inställning som är fel, till exempel:
```
[FEL] Inställningarna i .env: VECTOR_MIN_SCORE måste vara ett decimaltal med punkt, t.ex. 0.75, men är "0,75"
```

Starta om programmet efter ändringar. Efter ändrad chunkstorlek: kör `reset` och importera igen.

---

## 8. Så fungerar programmet

### Ansvarsfördelning

| Tjänst | Används till |
|---|---|
| **MongoDB** | Beständig lagring och källan till sanning: dokument, chunks och vektorer. Fulltextindex med svensk ordstamning och vektorindex. |
| **Redis** | Snabb, tillfällig data: cache med TTL, räknare (INCR), sökhistorik (LPUSH och LTRIM). Programmet fungerar även utan Redis, bara långsammare. |
| **Ollama** | Kör AI-modellen `bge-m3` lokalt och gör om text till vektorer med 1024 tal |

### Vad som händer vid import

1. Filen kontrolleras (format och storlek), läses in och dess SHA-256-hash räknas fram.
2. Hashen jämförs med tidigare importer: ny, oförändrad, uppdaterad eller dubblett.
3. Texten delas upp i chunks vid meningsgränser, med överlapp.
4. Varje chunk skickas till Ollama och får en vektor. Först när alla vektorer är klara sparas något, så att ett fel mot Ollama inte lämnar ett halvfärdigt dokument.
5. Dokumentet sparas i samlingen `documents` och chunkarna med vektorer i samlingen `chunks`.
6. Cachade sökresultat i Redis töms.

### Vad som händer vid sökning

1. Frågan normaliseras (små bokstäver, extra mellanslag och skiljetecken i slutet tas bort).
2. Redis kontrolleras. Finns svaret där returneras det direkt (`CACHE HIT`).
3. Annars söker programmet i MongoDB. Vid vektorsökning hämtas först frågans vektor, från Redis om den finns, annars från Ollama.
4. Svaret sparas i Redis med TTL och sökningen läggs till i historiken.
5. Svarar Redis inte hoppas steg 2 och 4 över, och sökningen går direkt mot MongoDB (`UTAN CACHE`).

### Data i MongoDB

| Samling | Innehåll |
|---|---|
| `documents` | En post per fil: sökväg, filnamn, hela innehållet, hash, antal chunks, tidsstämplar |
| `chunks` | En post per textbit: text, chunknummer, filnamn, referens till dokumentet, vektor |

### Nycklar i Redis

Alla nycklar börjar med `nosqlsok:`, så att de inte krockar med andra program som använder samma Redis. Nyckelnamnen finns samlade i klassen `RedisKeys`.

| Nyckel | Typ | Innehåll |
|---|---|---|
| `nosqlsok:cache:search:<hash>` | sträng med TTL | Fulltextresultat som JSON |
| `nosqlsok:cache:vsearch:<hash>` | sträng med TTL | Vektorresultat som JSON |
| `nosqlsok:cache:hsearch:<hash>` | sträng med TTL | Hybridresultat som JSON |
| `nosqlsok:qvec:<hash>` | sträng, TTL 24 h | Frågans vektor |
| `nosqlsok:history` | lista | De 20 senaste sökningarna |
| `nosqlsok:stats:*` | räknare | Antal importer, sökningar, cacheträffar och cachemissar |

`<hash>` är SHA-256, så att alla nycklar får samma längd. För sökresultat beräknas den av databasnamnet, AI-modellen, tröskelvärdet och den normaliserade frågan. Två program med olika inställningar som delar samma Redis får därför aldrig varandras resultat. För frågevektorer beräknas den av AI-modellen och frågan, så att en vektor från en modell aldrig jämförs med chunks från en annan.

### Projektstruktur

```
src/main/java/se/grupp/nosqlsok/
  App.java                           Startpunkt, kopplar ihop alla delar
  cli/CommandLoop.java               Menyn och kommandotolken
  config/AppConfig.java              Läser och kontrollerar .env
  db/MongoConnection.java            Anslutning till MongoDB
  db/RedisConnection.java            Anslutning till Redis
  embedding/EmbeddingClient.java     Gränssnitt: text → vektor
  embedding/OllamaEmbeddingClient    Hämtar vektorer från Ollama
  ingest/FileImporter.java           Import med hash- och dubblettkontroll
  ingest/Chunker.java                Delar upp text i chunks med överlapp
  ingest/Hasher.java                 SHA-256
  ingest/ImportSummary.java          Resultatet av en import
  repository/DocumentRepository      Sparar och hämtar dokument och chunks
  repository/StoredDocument.java     Ett dokument som det ligger i MongoDB
  search/TextSearcher.java           Gränssnitt för fulltextsökning
  search/VectorSearcher.java         Gränssnitt för vektorsökning
  search/FullTextSearch.java         Fulltextsökning i MongoDB
  search/VectorSearch.java           Vektorsökning och vektorindex i MongoDB
  search/HybridSearch.java           Sammanslagning med Reciprocal Rank Fusion
  search/SearchService.java          Cache, historik och räknare runt sökningarna
  search/Snippets.java               Utdrag ur texten
  cache/KeyValueStore.java           Gränssnitt för Redis
  cache/RedisStore.java              Redis via Jedis
  cache/RedisKeys.java               Alla nyckelnamn i Redis
  cache/StoreUnavailableException    Redis svarar inte
  cache/SearchCache.java             Cache för sökresultat och frågevektorer
  cache/SearchHistory.java           Sökhistorik
```

**Varför gränssnitt?** `SearchService` känner bara till gränssnitten `TextSearcher`, `VectorSearcher`, `EmbeddingClient` och `KeyValueStore`, inte MongoDB, Ollama eller Redis direkt. Det gör att sökningen kan testas med låtsasobjekt utan att någon databas körs, och att Redis kan bytas ut utan att sökkoden ändras.

---

## 9. Säkerhet och felhantering

**Inga hemligheter i koden**
- Lösenord och inloggning läses bara från `.env`. Saknas `MONGO_USER` eller `MONGO_PASSWORD` startar inte programmet. Kan `.env` inte tolkas visas ett fast felmeddelande, så att inga rader ur filen, och därmed inga lösenord, skrivs ut.
- Ett enskilt kommando, till exempel `check`, avslutar med felkod 1 om kommandot är okänt eller misslyckas, så att skript kan se att något gick fel.
- `.env` står i `.gitignore` och checkas aldrig in. `.env.example` innehåller bara ett exempellösenord, och programmet varnar om det fortfarande används.
- Inloggningen till MongoDB byggs med `MongoCredential` i stället för en anslutningssträng. Lösenordet hamnar därför aldrig i en textsträng som kan loggas, och specialtecken som `@` och `:` i lösenordet fungerar.
- `AppConfig.toString()` maskerar lösenorden med `******`, så att de inte syns om inställningarna skrivs ut.

**Kontroll av indata**
- Alla värden i `.env` kontrolleras vid start: heltal, decimaltal, intervall och adresser. Felmeddelandet säger vilken inställning som är fel.
- Bara .txt och .md läses in. Filer över 5 MB hoppas över, så att en stor fil inte kan fylla minnet. Symboliska länkar (symlinks) läses aldrig in, så att en länk i en mapp inte kan peka ut en fil någon annanstans på datorn.
- Filnamn i `show` behandlas som text och inte som sökmönster (`Pattern.quote`), så att tecken som `.*` inte kan matcha alla dokument.

**Nätverk**
- Portarna i `docker-compose.yml` är bundna till `127.0.0.1`, så att databaserna bara går att nå från den egna datorn och inte från andra på nätverket.
- Alla anslutningar har tidsgränser (MongoDB 5 s för anslutning och 30 s för svar, Redis 2 s, Ollama 5 s för anslutning), så att programmet aldrig hänger sig.
- Redis kan skyddas med lösenord via `REDIS_PASSWORD`. Programmet skickar då lösenordet, men Redis-containern i `docker-compose.yml` kräver inget lösenord från början. Servern måste därför också ställas in, till exempel genom att lägga till följande under tjänsten `redis` i `docker-compose.yml`:
  ```yaml
  command: ["redis-server", "--requirepass", "${REDIS_PASSWORD}"]
  ```
  Starta sedan om Redis med `docker compose up -d redis`. Lösenordet läses då från `.env` av både Docker Compose och programmet, så samma regler för tecken gäller som för `MONGO_PASSWORD`. Utan den här inställningen godtar Redis alla anslutningar, oavsett `REDIS_PASSWORD`.

**Felhantering**
- Ett fel i ett kommando fångas i `CommandLoop` och visas som ett begripligt meddelande. Programmet fortsätter.
- Redis-fel görs om till ett eget undantag, `StoreUnavailableException`. Sökningen fortsätter då mot MongoDB, och under samma sökning görs inga fler försök mot Redis.
- Alla anslutningar och filströmmar öppnas med try-with-resources, så att de stängs även vid fel.
- Vid import skapas alla vektorer innan något sparas, och filens hash sparas sist, när alla chunks är på plats. Avbryts importen ser nästa import filen som ändrad och gör om den.
- Är en text för lång för AI-modellen ger Ollama ett fel i stället för att tyst klippa texten (`truncate: false`).

---

## 10. Motivering av våra val

**Chunkstorlek: 220 ord, 30 ords överlapp**
Uppgiften anger 300–500 tokens per chunk och 10–15 % överlapp. Svensk text ger cirka 1,3–1,5 tokens per ord med `bge-m3`, så 220 ord blir cirka 300–330 tokens. 30 ord är cirka 13 % överlapp. Texten delas vid meningsgränser, så att ingen mening klipps mitt itu. Storleken mäts i ord eftersom Java saknar modellens tokeniserare.

Vi testade även 150 ord. Det gav mer precisa träffar på enskilda detaljer – Kiruna-stycket om norrsken fick likhet 0,792 i stället för 0,753 – men ligger under uppgiftens krav. Det visar avvägningen: små chunks ger precision, stora ger sammanhang.

**Embedding-modell: bge-m3**
Texterna är på svenska. `nomic-embed-text` är tränad främst på engelska, medan `bge-m3` är flerspråkig och klarar längre texter. Den ger vektorer med 1024 tal.

**MongoDB och Redis**
MongoDB är källan till sanning: allt som ska finnas kvar sparas där. Redis innehåller bara sådant som kan återskapas – cache, räknare och historik. Därför fungerar programmet även om Redis är nere.

**Tröskelvärde: 0,75**
Med `bge-m3` ligger nästan alla likhetspoäng mellan 0,74 och 0,82. Vi testade 0,77, men det filtrerade bort Marrakech på frågan "varm stad nära öken". 0,75 fungerar som ett golv mot brus. Slutsatsen är att vektorpoängen visar *ordning*, inte sanning: rätt text hamnar först, men ett fast värde kan inte avgöra om en text passar.

**Hybridsökning**
Hjälper när frågan innehåller ett ovanligt ord som står exakt i texten ("norrsken" lyfter Reykjavik). Blir sämre när frågan består av vanliga ord ("varm" lyfter Reykjavik på grund av "varma källor"). Därför finns alla tre sökningarna kvar.

**Innehållet i texterna påverkar resultatet**
Vektorsökningen sammanfattar en hel chunk. En text som tydligt beskriver klimat och landskap ("varmt och torrt", "halvöken") hittas bättre än en som bara nämner ett ord i förbigående. Vi har därför låtit städerna täcka samma ämnen, med fakta och inte med upprepade sökord.

---

## 11. Tester

Högerklicka på `src/test/java` i IntelliJ och välj **Run 'All Tests'**.

**Enhetstester** kräver inga databaser och går på någon sekund:

| Testklass | Testar |
|---|---|
| `SearchServiceTest` | Sökningen med låtsasobjekt: att MongoDB och Ollama inte anropas vid cacheträff, att sökningen fungerar när Redis är nere, historik och räknare |
| `AppConfigTest` | Kontroll av `.env`: saknat lösenord, felaktiga värden, att lösenord aldrig syns i utskrifter |
| `SearchCacheTest` | Nyckelnamn, översikten i `cache`, tömning, trasiga cacheposter |
| `ChunkerTest` | Storleksgräns, meningsgränser, överlapp, rubriker, att ingen text försvinner |
| `HasherTest` | SHA-256: kända värden, svenska tecken, att samma innehåll ger samma hash |
| `QueryNormalizationTest` | Att frågor som betyder samma sak får samma cachenyckel |
| `SnippetsTest` | Utdrag runt sökordet, även för böjda former och när frågan innehåller korta ord |
| `HybridSearchTest` | Sammanslagning av fulltext och vektor efter placering |

`SearchServiceTest` och `SearchCacheTest` använder `InMemoryStore`, ett lager i minnet som ersätter Redis och som kan låtsas vara nere.

**Integrationstester** körs mot **tillfälliga databaser** som startas med [Testcontainers](https://testcontainers.com/). Varje testkörning startar en egen MongoDB Atlas Local och en egen Redis i Docker, och tar bort dem automatiskt efteråt. Testerna påverkar därför aldrig programmets riktiga data, och de kan köras på vilken dator som helst som har Docker igång – utan `.env` och utan att `docker compose` behöver köras.

| Testklass | Testar |
|---|---|
| `FileImporterIntegrationTest` | Alla utfall vid import, för stora filer, `list`, `show` och att filnamn inte tolkas som sökmönster |
| `SearchCacheIntegrationTest` | Cache med TTL, att poster går ut, frågevektorer, tömning med SCAN, historik |
| `SearchServiceIntegrationTest` | Fulltext-, vektor- och hybridsökning, vektorindex, cacheträffar, tröskelvärde, räknare |
| `OllamaEmbeddingClientIntegrationTest` | Den riktiga AI-modellen: 1024 dimensioner, och att den förstår innebörd på svenska |

**Så är testerna uppbyggda** (se `ContainerTestBase`):
- **MongoDB Atlas Local och inte vanlig MongoDB.** Vektorsökningen (`$vectorSearch`) kräver Atlas sökmotor, och vanlig `mongo:latest` saknar den. Testcontainers har en färdig klass för detta, `MongoDBAtlasLocalContainer`.
- **Samma images som i `docker-compose.yml`** (`mongodb/mongodb-atlas-local:latest` och `redis:latest`), så att inget extra behöver laddas ner.
- **Containrarna startas en gång per testkörning** och delas av alla testklasser. Att starta Atlas Local tar en stund, så det sparar tid. Mellan testerna töms databaserna, så att testerna inte påverkar varandra.
- **Lösenordet till test-MongoDB slumpas** vid varje körning, så att inget lösenord står i koden ens i testerna.
- **Anslutningen sker med programmets egen kod** (`AppConfig`, `MongoConnection`, `RedisConnection`), riktad mot containrarnas portar. Det är alltså samma kod som testas.
- **Vektorerna kommer från en låtsasmodell**, `WordCountEmbeddingClient`, som räknar ord. Den riktiga modellen är över 1 GB och skulle behöva laddas ner till varje ny container. Låtsasmodellen gör testerna snabba och förutsägbara, och den räcker för att pröva hela kedjan: import, vektorindex, `$vectorSearch`, cache och tröskelvärde.
- **Den riktiga modellen testas separat** i `OllamaEmbeddingClientIntegrationTest`, mot den Ollama som körs med `docker compose`. Testet läser bara text och ändrar ingenting.

**Om Docker inte är igång** hoppas integrationstesterna över i stället för att misslyckas (`@Testcontainers(disabledWithoutDocker = true)`). Testet av Ollama hoppas över om Ollama inte svarar.

Första körningen tar längre tid, eftersom Atlas Local ska starta och ett vektorindex ska byggas. Räkna med en till två minuter.

Bara enhetstesterna: `mvn test -DexcludedGroups=integration`

---

## 12. Felsökning

**`check` visar `[FEL] MongoDB: Exception authenticating`**
MongoDB-containern skapades utan rätt användare, oftast för att `docker compose up -d` kördes innan `.env` fanns. Kör från projektmappen:
```powershell
docker compose config | findstr MONGODB_INITDB
```
Visas ditt användarnamn och lösenord läser Compose `.env` korrekt. Skapa då om MongoDB:
```powershell
docker rm -f nosqlsok-mongodb
docker volume ls
docker volume rm <prefix>_mongo-config <prefix>_mongo-data <prefix>_mongot-data
docker compose up -d mongodb
```
`<prefix>` är namnet på projektmappen med små bokstäver, som `docker volume ls` visar. Ta **inte** bort `<prefix>_ollama-data`, då måste AI-modellen laddas ner igen.

**Programmet startar inte: `[FEL] Inställningarna i .env: …`**
Meddelandet säger vilken inställning som är fel. Rätta den i `.env` och starta om.

**Sökningar visar `[UTAN CACHE]`**
Redis svarar inte. Sökningarna fungerar ändå. Starta Redis med `docker compose up -d redis` och kontrollera med `check`.

**`check` visar `[FEL] Ollama`**
Modellen är inte nedladdad, eller Ollama är inte igång. Kör `docker compose up -d` och `docker compose exec ollama ollama pull bge-m3`.

**Efter ändringen av `docker-compose.yml` till 127.0.0.1**
Containrarna måste skapas om för att den nya portinställningen ska gälla. Kör `docker compose up -d`. Data och AI-modellen finns kvar i volymerna.

**`no configuration file provided: not found`**
Terminalen står inte i projektmappen. Öppna terminalen i IntelliJ, som startar i rätt mapp, eller gå dit med `cd`.

**`mvn` känns inte igen**
Maven är inte installerat som eget kommando i Windows. Kör programmet och testerna från IntelliJ i stället.

**Alla filer blir `[DUBBLETT]` vid import**
Dokumentmappen har flyttats eller bytt namn. Programmet sparar hela sökvägen och känner igen innehållet på hashen. Kör `reset` och importera igen.

**En ändring syns inte i sökresultatet**
Svaret ligger kvar i cachen (`[CACHE HIT]`). Kör `cache clear`, eller vänta ut livslängden (5 minuter).

**Integrationstesterna visas som överhoppade (skipped)**
Docker är inte igång. Starta Docker Desktop och kör testerna igen. Testcontainers behöver Docker men inte `docker compose`.

**Första `vsearch` tar lång tid**
Vektorindexet skapas, eller AI-modellen laddas in i minnet efter en stunds vila. Nästa sökning går snabbt.

---

## 13. Arbeta i Git

Projektet byggdes först som en prototyp som Peter tog fram och som hela gruppen testade. Den delades sedan upp i fyra steg som lades in i repot ett i taget, var och en via en pull request från den ansvariges egen branch:

| Steg | Område | Ansvarig | Branch |
|---|---|---|---|
| 1 | Grund: inställningar, anslutningar, meny | Peter | `peter-branch` |
| 2 | Redis: cache, historik, räknare | Jelena | `jelena-branch` |
| 3 | Import: chunkning, hash, dubbletter, dokument | Oliver | `oliver-branch` |
| 4 | Sökning: fulltext, vektor, hybrid | Gemensamt | |

Pull requests granskas av någon annan i gruppen och slås ihop med **Squash and merge**. Ingen pushar direkt till `main`.

- `main` ska alltid gå att bygga och köra.
- Arbeta i din egen branch och hämta det senaste från `main` innan du börjar (`git pull origin main`).
- **Kontrollera alltid med `git status` före commit att `.env` inte är med.** Den innehåller lösenordet och ska stoppas av `.gitignore`. Kontrollera med `git check-ignore -v .env`.
- Kontrollera med `git remote -v` vart du pushar, om du har flera kopior av projektet.

```powershell
git checkout <namn>-branch
git pull origin main
git add .
git status
git commit -m "Beskrivning av ändringen"
git push
```
