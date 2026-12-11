# Taliskers-inn

Victorian RPG (London, 1888) — a text-based, turn-based historical RPG written in Java 21.

## What this is

A deterministic text adventure where you play as a gentleman adventurer in foggy London, November 1888, accompanied by Arthur, a former Bow Street Runner. Navigate streets, interact with containers, manage inventory, save/load your game, and (optionally) let an AI Game Master narrate via Google Gemini.

## Project structure

```
src/main/java/game/
  Main.java              CLI entry point (JLine terminal UI)
  engine/
    GameEngine.java      Core game loop: input parsing, movement, meta-commands, teleport
    SpatialGraph.java    Room grid indexed by x:y:z coordinates
  gm/
    GameMasterService.java   AI referee (LangChain4j + Gemini) with offline fallback
    GmTools.java           Game-master tools for spatial queries
    NarrativeMemory.java   Turn-by-turn memory for the GM
  model/                 Immutable data records (PlayerState, RoomNode, Item, etc.)
  repository/            ItemRepository (loads items.json)
  save/                  SaveManager (quicksave, manual save, load)
  world/                 World Generation Agent (NEW)
    WorldAgent.java      Cartography agent: generates & polices the map
    WorldNode.java       Lightweight node record (id, layer, coords, exits, parent)
    Layer.java           ROOM -> STREET -> DISTRICT -> CITY (n+3 loading)
    GenerationValidator.java   Strict anti-hallucination gate for generated nodes
    GenerationRules.java       Central rule config (naming, era-lock, geometry, etc.)
    GenerationRequest.java     Input DTO for generation requests
    NodeStore.java             JSONL append-friendly node store (data/world_nodes.jsonl)
    GeminiWorldProposer.java   LLM proposal via Gemini (reads GEMINI_API_KEY from env)
src/main/resources/data/items.json  12 Victorian-era items
src/test/java/game/   JUnit 5 tests for all core modules
```

## Build & run

### Prerequisites

- **Java 21 JDK** — the system JRE alone lacks `javac`. Use the JDK in your home folder:
  ```bash
  export JAVA_HOME=/home/thomas/.jdks/ms-21.0.9
  export PATH="$JAVA_HOME/bin:$PATH"
  ```
- **Maven 3.8+**

### Build

```bash
cd /home/thomas/taliskers-inn-test
mvn package
```

### Run

**Desktop UI (JavaFX):**
```bash
mvn javafx:run
```

**Terminal CLI:**
```bash
CP="target/classes:$(mvn -q dependency:build-classpath -Dmdep.outputFile=/tmp/cp.txt && cat /tmp/cp.txt)"
java -cp "$CP" game.Main
```

### API key (optional)

The game runs fully offline without an API key. For live GM narration and LLM-powered world generation, set:

```bash
export GEMINI_API_KEY="your-key-from-https://aistudio.google.com/app/apikey"
```

**Never commit this key to git.** It's read from the environment only.

## In-game commands

### Meta-commands (original)
| Command | Effect |
|---------|--------|
| `/help` | Show command list |
| `/stats` | Show player attributes, meters (Health, Intoxication, Composure, Gentleman %), item bonuses, and companion stats |
| `/inventory` / `/inv` | Show player & companion inventory |
| `/use <item>` | Use or consume an inventory item (e.g. bandages, laudanum, whisky) |
| `/quicksave` | Save to quicksave slot |
| `/quickload` | Load quicksave |
| `/save <name>` | Save to named slot |
| `/load <name>` | Load named slot |
| `/quit` / `/exit` | Leave the game |

### Navigation (original)
Type a direction: `north`, `south`, `east`, `west`, `up`, `down`

### World Generation Agent (NEW)
| Command | Effect |
|---------|--------|
| `/world` | Show world statistics (nodes, visited, heard of, unknown) |
| `/whereami` | Show your coordinates, current place, nearby known places |
| `/ask` | Ask a street vendor — discovers a nearby unknown place |
| `/travel <place>` | Travel toward a discovered place (street-by-street); teleport if visited |
| `/teleport <place>` | Teleport directly to a previously visited place |

### Discovery model
- **Undiscovered** — you've never heard of it. Cannot go there. Use `/ask` first.
- **Discovered** — you heard about it via `/ask`. Can `/travel` there street-by-street.
- **Visited** — you've been there. Can `/teleport` directly.

## World generation rules

Generated nodes must pass a strict validator before being added to the map:

- **Naming**: `snake_case` IDs; Victorian-plausible names (capital start, no modern branding)
- **Era lock**: No post-1888 technology (cars, telephones, electricity, internet, etc.)
- **Geometry**: Coordinates within bounds; no collisions per layer
- **Hierarchy**: ROOM → STREET → DISTRICT → CITY parent chain enforced
- **Connectivity**: No orphaned/unreachable nodes
- **Storage**: Descriptions ≤300 chars; world capped at 10,000 nodes

The LLM proposes nodes; the validator enforces rules. Invalid proposals are auto-corrected or replaced with deterministic templates.

## Testing

```bash
mvn test
```

## Repository

- Remote: `git@github.com:DrTriac/Taliskers-inn.git`
- Branch `Test` — development fork for the World Generation Agent
- Branch `main` — stable release
