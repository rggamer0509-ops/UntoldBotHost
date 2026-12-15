# UntoldBotHost — Stage 1

Paper plugin foundation for a **local-only** web manager.

## Requirements
- Paper 26.3
- Java JDK 25
- Maven 3.9+
- Server host must allow plugins to bind a localhost HTTP port.

## Build
Run from this folder:
```powershell
mvn clean package
```
The plugin JAR will be:
`target/untoldbothost-0.1.0.jar`

## Install
1. Stop the Paper server.
2. Put the JAR in the server's `plugins` folder.
3. Start the server.
4. Run `/web manager` as an OP.
5. Click the link in Minecraft chat, on the **same computer that runs the Minecraft server**.
6. Run `/web status` or `/web close`.

## Commands
- `/web manager` — starts the local panel and creates a 10-minute token.
- `/web status` — shows panel status.
- `/web close` — stops the panel and revokes the token.

## Local-only behavior
The HTTP server binds to `127.0.0.1`, not `0.0.0.0`. This means the panel is accessible only from the server machine itself. A player on another computer cannot open that localhost address.

## Current scope
This is a starter build: authenticated dashboard + safe top-level file listing in `plugins/UntoldBotHost/bots/`. It does not yet execute bot code or allow uploads/edits. Those are planned next stages.

Do not put real Discord tokens in public files or share the temporary manager URL.
