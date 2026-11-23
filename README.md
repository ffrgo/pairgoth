# Pairgoth

Welcome to Pairgoth, your Go Pairing Engine!

Pairgoth is a Go tournament pairing engine designed to make your tournament experience effortless. pairgoth is the successor of [opengotha](https://github.com/lucvannier/opengotha), the well known pairing system software developed by [Luc Vannier](http://vannier.info/jeux/accueil.htm) and uses the same algorithm internally, as well as import and export features towards its format.

Pairgoth supports the Swiss pairing system, ideal for championships with no handicap games, the McMahon pairing system, more suited for classical tournaments and cups, and the French system, a Swiss with a sliding starting bonus. Tournaments can be individual or played in teams (pairgo, rengo, teams of two to five players). Your feedback is most welcome!

## Features

- **Several operators at once**: referees can work on the same tournament from several computers, every change shows up on every open screen (instantly over HTTP/2, within 20 seconds otherwise).
- **Undo**: every action is archived, and a tournament can be taken back to any earlier state from its history.
- **Alternative pairings**: when several pairings are equally good, browse them before the round starts.
- **Publishing**: pairings, results and standings can be pushed to the tournament's website. For a WordPress site, the [plugin](wordpress-plugin/README.md) in this repository is all it takes; any other site can implement the [webhook](doc/technical.md#pairgoth-webhook-specification).
- **Event website integration**: a registration website can feed and drive pairgoth through its [API](doc/technical.md#pairgoth-api-specification) (players import and re-import, single sign-on, per-operator visibility of tournaments). See the [deployment profiles](doc/technical.md#deployment-profiles).
- **Ratings**: players lookup in the EGF, FFG and AGA rating lists, with ratings refresh.
- **Import and export**: OpenGotha files (both ways), EGF and FFG result files, CSV and HTML standings.
- **Placement criteria** following the EGF tournament system rules, with distinct criteria for the pairings and for the standings if needed.
- Interface in English, French, German and Korean.

Changes are listed in the [changelog](CHANGELOG.md).

## Documentation

- [Tutorial](doc/tutorial.md): running a tournament, step by step
- [Pairing](doc/pairing.md): pairing systems and parameters
- [Reference](doc/reference.md): the tournament model and placement criteria
- [Technical](doc/technical.md): deployment, configuration, API and webhook specifications

## How to use

Please refer to [Pairgoth](https://pairgoth.jeudego.org) landing page.

## Sources structure

```
.
├── pairgoth.properties.example ............... Executable property file to instanciate
├── standalone.sh ............................. Executable run script, linux
├── standalone.bat............................. Executable run script, windows
├── server.sh.................................. Server launch script, linux
├── client.sh.................................. Client launch script, linux
├── debug-server.sh............................ Server debugging script, linux
├── debug-client.sh............................ Client debugging script, linux
├── debug.bat.................................. Standalone debugging script, windows
├── test.sh ................................... Executable test script, linux
├── curl.sh ................................... API example script, linux
├── version.sh ................................ Version bump script, linux
├── create-user.sh ............................ User creation script, linux
├── application ............................... Executable final packaging
├── webserver ................................. Web container
├── docker .................................... Docker packaging
│   ├── compose.yml ........................... Docker compose service
│   └── run.sh ................................ Docker launch script
├── installer ................................. Windows installer packaging
├── doc ....................................... Documentation
├── wordpress-plugin .......................... WordPress plugin publishing pairings, results and standings
├── pairgoth-common............................ Shared utility code library
├── api-webapp ................................ Engine web application
│   └── src
│       ├── main
│       │   ├── kotlin ........................ Engine kotlin sources (the real meat is here!)
│       │   └── webapp ........................ Engine API webapp root
│       │       └── WEB-INF ................... Engine API webapp configuration
│       └── test
│           └── kotlin ........................ Engine webapp API unit tests
└── view-webapp ............................... View web application
```

## API Webapp sources structure

```
api-webapp/src/main/kotlin/org/jeudego/pairgoth
├── api .................................... API handlers
├── ext .................................... External: import/export features
├── model .................................. Domain logic model
├── pairing ................................ Pairing solvers
├── store .................................. Persistence handlers
└── web .................................... Web interface
```

Tests are located in `api-webapp/src/test/kotlin`

## Building and running

### Executable

You need maven and a JDK 17 or later installed.

Copy and adapt `pairgoth.properties.example` towards `pairgoth.properties`, if needed. Otherwise pairgoth uses sensible defaults. Every property is documented in [doc/technical.md › Configuration](doc/technical.md#configuration).

Just running `./standalone.sh` or `./standalone.bat` should build and run the engine and the view webapps.

### Docker

Under windows, please use the WSL.

You need docker installed, and the current user being in the `docker` group.

Copy and adapt `pairgoth.properties.example` towards `docker/pairgoth.properties`, if needed.

Build with `mvn package`, then run `./run.sh` in the `docker` directory: it picks up the freshly built engine and runs it in a container.

## Debugging

The `./server.sh` will launch the server in debugging mode, with a remote debugger socket on port 5005.

The `./client.sh` will launch the web client in debugging mode, with a remote debugger socket on port 5006.

The corresponding `./debug-...` scripts will do the same with additional debugging features like automatic re-compilation of CSS files, automatic reloading of template files, etc.

## License

Pairgoth is released under the [Apache License, version 2.0](LICENSE).

The WordPress plugin in `wordpress-plugin/` is released under the GPL, version 2 or later, as WordPress plugins are.
