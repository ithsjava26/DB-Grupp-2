# nosql-sok – DB-Grupp-2

Ett kommandoradsprogram i Java som läser in textdokument (.txt och .md) i MongoDB och låter användaren söka i dem med fulltext, vektorer och en kombination av båda. Redis används som cache och för räknare och sökhistorik. Vektorerna skapas av en lokal AI-modell (`bge-m3`) i Ollama, så ingenting skickas till internet och ingen API-nyckel behövs.

## Så arbetar vi

Projektet bygger på en prototyp som Peter tog fram och som hela gruppen har testat. Den delas nu upp i fyra steg som läggs in i repot ett i taget. Varje steg går att bygga och köra, och har sina egna tester. Den som ansvarar för ett steg går igenom koden och testerna för sitt område och kan förklara det på redovisningen.

| Steg | Område | Ansvarig | Status |
|---|---|---|---|
| 1 | Grund: inställningar, anslutningar, meny | Peter | ✔ klart |
| 2 | Redis: cache, historik, räknare | Jelena | ✔ klart |
| 3 | Import: chunkning, hash, dubbletter, dokument | Oliver | ✔ klart |
| 4 | Sökning: fulltext, vektor, hybrid | Gemensamt | – |

**Regler i repot**
- Var och en arbetar i sin egen branch: `peter-branch`, `jelena-branch` och `oliver-branch`.
- Ingen pushar direkt till `main`. Allt går via en pull request som någon annan i gruppen granskar och godkänner.
- Den som granskar kör testerna innan pull requesten godkänns.
- Pull requests slås ihop med **Squash and merge**.
- `.env` checkas aldrig in. Kontrollera med `git status` före varje commit.

```powershell
git checkout <namn>-branch
git pull origin main
# ... lägg in ändringarna och kör testerna ...
git add .
git status
git commit -m "Beskrivning av ändringen"
git push
```
Skapa sedan en pull request från den egna branchen till `main`.

## Krav

- Java 21 eller senare
- IntelliJ IDEA (Maven är inbyggt)
- Docker Desktop, som kör MongoDB, Redis och Ollama, och som testerna använder för tillfälliga databaser

## Installation

Gör stegen i den här ordningen. `.env` måste finnas innan `docker compose up -d` körs, annars skapas MongoDB utan användare.

```powershell
git clone https://github.com/ithsjava26/DB-Grupp-2.git
cd DB-Grupp-2
copy .env.example .env
```
Öppna `.env` och byt `MONGO_PASSWORD=byt-mig` mot ett eget lösenord. Undvik tecknen `$ " ' \ #` och backtick, och mellanslag först eller sist: Docker Compose tolkar dem annorlunda än programmet, så programmet stoppar sådana lösenord med ett felmeddelande.

```powershell
docker compose up -d
docker compose ps
docker compose exec ollama ollama pull bge-m3
```
Vänta tills MongoDB visar `(healthy)`. Modellen är cirka 1,2 GB och laddas bara ner en gång.

Öppna mappen i IntelliJ, kör `src/main/java/se/grupp/nosqlsok/App.java` och skriv `check`. Tre gröna rader betyder att allt fungerar:
```
[OK]  MongoDB 8.x.x (databas 'nosqlsok')
[OK]  Redis svarar PONG
[OK]  Ollama bge-m3 ger vektorer med 1024 dimensioner
```

## Kommandon

| Kommando | Vad det gör |
|---|---|
| `import <sökväg>` | Läser in en fil eller alla .txt- och .md-filer i en mapp, t.ex. `import dokument/stader` |
| `list` | Visar inlästa dokument |
| `show <filnamn>` | Visar ett dokument i sin helhet, t.ex. `show rom` |
| `reset` | Tar bort alla dokument (frågar först) |
| `history` | Visar de senaste sökningarna |
| `stats` | Visar räknare och statistik |
| `cache` | Visar vad som ligger i cachen |
| `cache clear` | Tömmer cachen |
| `check` | Kontrollerar att MongoDB, Redis och Ollama svarar |
| `help` | Visar menyn |
| `exit` | Avslutar |

## Inställningar i .env

| Inställning | Standard | Betydelse |
|---|---|---|
| `MONGO_USER`, `MONGO_PASSWORD` | – (måste anges) | Inloggning till MongoDB |
| `MONGO_HOST`, `MONGO_PORT`, `MONGO_DATABASE` | `localhost`, `27017`, `nosqlsok` | Var MongoDB finns |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, tomt | Var Redis finns, och valfritt lösenord |
| `OLLAMA_URL`, `EMBEDDING_MODEL` | `http://localhost:11434`, `bge-m3` | Var Ollama finns och vilken modell som används |
| `CACHE_TTL_SECONDS` | `300` | Hur länge sökresultat ligger i cachen |
| `CHUNK_MAX_WORDS`, `CHUNK_OVERLAP_WORDS` | `220`, `30` | Chunkstorlek och överlapp i ord |
| `VECTOR_MIN_SCORE` | `0` (`0.75` i `.env.example`) | Lägsta likhet för vektorträffar |

Alla värden kontrolleras när programmet startar. Ett felaktigt värde ger ett meddelande som säger vilken inställning som är fel.

## Säkerhet

- Inga lösenord i koden. Inloggningen läses från `.env`, och programmet startar inte om den saknas.
- Inloggningen till MongoDB byggs med `MongoCredential`, så lösenordet hamnar aldrig i en anslutningssträng.
- Lösenord maskeras (`******`) om inställningarna skrivs ut.
- Portarna i `docker-compose.yml` är bundna till `127.0.0.1`, så databaserna bara nås från den egna datorn.
- Alla anslutningar har tidsgränser, och fel i ett kommando stänger aldrig programmet.
- Bara .txt och .md läses in, filer över 5 MB och symboliska länkar hoppas över, och filnamn i `show` tolkas inte som sökmönster.

## Tester

Högerklicka på `src/test/java` i IntelliJ och välj **Run 'All Tests'**.

- **Enhetstester** kräver inga databaser.
- **Integrationstester** startar tillfälliga databaser med [Testcontainers](https://testcontainers.com/): en MongoDB Atlas Local och en Redis i Docker, som tas bort automatiskt efteråt. Testerna rör alltså aldrig programmets riktiga data och behöver ingen `.env`. Om Docker inte är igång hoppas de över.
- **Testet av AI-modellen** körs mot den Ollama som startats med `docker compose`, och hoppas över om den inte svarar.

| Testklass | Testar |
|---|---|
| `AppConfigTest` | Kontroll av `.env`, och att lösenord aldrig syns |
| `ConnectionsIntegrationTest` | Anslutningar till MongoDB och Redis, och Redis-lagret |
| `OllamaEmbeddingClientIntegrationTest` | Den riktiga AI-modellen |
| `HasherTest` | SHA-256 |
| `SearchCacheTest` | Cache, nyckelnamn och tömning, med ett lager i minnet |
| `SearchCacheIntegrationTest` | Cache med TTL, frågevektorer och historik mot riktig Redis |
| `ChunkerTest` | Uppdelning i chunks med överlapp |
| `FileImporterIntegrationTest` | Alla utfall vid import, `list` och `show` |
