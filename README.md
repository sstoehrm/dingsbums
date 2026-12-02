<p align="center">
  <img src="public/icons/dingsbums.svg" alt="dingsbums" width="160" height="160">
</p>

<h1 align="center">dingsbums</h1>

<p align="center">
  A digital collaboration whiteboard: open a session, share its link, and draw
  together in real time.
</p>

<p align="center">
  <a href="#features">Features</a>
  &nbsp;·&nbsp;
  <a href="#installation">Installation</a>
  &nbsp;·&nbsp;
  <a href="#boards-from-claude-code">Boards from Claude Code</a>
  &nbsp;·&nbsp;
  <a href="#development">Development</a>
  &nbsp;·&nbsp;
  <a href="docs/superpowers/specs/2026-10-06-whiteboard-design.md">Design</a>
  &nbsp;·&nbsp;
  <a href="#tools-used">Tools used</a>
</p>

---

No accounts, no setup: create a session and send the link (`/#<session-id>`)
to whoever should join. Everyone on it edits the same board live.

![dingsbums demo](docs/demo.gif)

## Why the name

*Dingsbums* is German for "thingamajig": the word for a thing whose name you
can't think of right now. That's what a whiteboard is full of.

## Features

- See who is here: everyone's name in the top left, their pointers with their
  names on the board, and what they have selected outlined in their colour.
  You give your name once; this browser remembers it (click it to change it).
- History: select something and open History to see who created, moved,
  edited, coloured, locked or deleted it, and when. It travels with an export.
- Frames, sticky notes, text, shapes (circle, rectangle, star, arrow) and
  connections between them.
- Dots and boxes that measure them, for dot voting: a counting box shows how
  many dots lie in it, a scale the average position of its dots from 0 to 10
  along x, a two-axis scale along x and y (y counts up). The number sits below
  the box, or above, left or right, picked in the toolbar above it. A box is
  transparent until you pick a fill for it in the toolbar.
- Likes and dislikes on sticky notes: select notes and press the thumbs up or
  down in the toolbar above them. Each person (each browser) has one vote per
  note: the other thumb switches it, the same thumb again takes it back, and
  the thumb shows as pressed while it is yours on every selected note. A note
  shows its counts in its corner once it has any, for everyone. Votes aren't
  undone, and a locked note still takes them.
- A timer for timeboxing, one per board. The stopwatch at the bottom right
  shows or hides its window (hidden to begin with; this browser remembers
  it), and a dot on the stopwatch says it is running while hidden. Type the
  time (5, 4:30 or 1:00:00, five minutes to begin with) and
  press Start. Everyone on the board sees the same countdown, and anyone can
  stop (pause) it, start it again or reset it. When it runs out, every
  browser on the board plays a short chime (once you have clicked or typed
  on the page: browsers allow sound only then). It stays out of undo, export
  and import.
- Hidden votes: Hide in the toolbar above a box, and until Reveal each person
  sees only their own dots in it, and the box just says "hidden". This only
  hides in the app: every browser still receives every dot.
- Fill and text colours, groups, locking, undo/redo.
- Layering: bring a selection (or group) to the front, forward, backward or
  to the back from the toolbar above it; Home and End for front and back.
- Drag the grip at the left of that toolbar to move the selection: handy for
  small objects or when zoomed far out, where the resize handles cover them.
- The arrow keys move a selection by one unit, with Shift by ten; holding a
  key is one step to undo.
- Resizing an image by a corner keeps its aspect ratio; the handles in the
  middle of its edges stretch it.
- Paste images and text straight onto the board. SVG, as a file or as
  markup, lands as a picture that stays sharp at any zoom.
- Copy and paste (Ctrl+C, Ctrl+V) whatever is selected, images included, also
  into another board: the copies keep their layout and the connections
  between them, and land beside the originals or in the middle of the view.
  A single copied image also pastes as a picture into other apps (on https or
  localhost; elsewhere the browser keeps copies within dingsbums); an SVG
  goes as SVG too, and as its markup into a text editor.
- An infinite canvas: scroll to pan (shift + wheel sideways), ctrl + wheel or
  the + and − buttons to zoom.
- Hand mode (the hand beside the zoom, or H) for a mouse: drag the empty canvas to
  pan, the wheel zooms, Shift- or Ctrl-drag draws a selection box (Shift adds
  to the selection). This browser remembers it.
- Frames, boxes (filled or not) and shapes without a fill are grabbed by their outline;
  inside one you pan (hand mode) or draw a selection box.
- Mark what I placed (the person beside the hand, on by default): my dots get a
  pip in the middle and my sticky notes a small person in the corner, only on
  my screen. This browser remembers it.
- Keys for the tools: V select, T text, F frame, S shapes (again: the next
  shape), N sticky note, L connection, D dot, C counting box, X scale, Y
  two-axis scale. Picking the active tool again, by key
  or button, goes back to Select; a hint at the bottom says what to do.
- Export a board as a `.tar` and import it again, or have Claude Code
  prepare one: see [Boards from Claude Code](#boards-from-claude-code).
- A quiet parchment look by default, twelve more colour themes, or follow
  the OS light/dark setting. Themes only change the colours.

Sessions live in the server's memory. A session nobody has open for 15
minutes is gone, so export what you want to keep.

## Installation

Linux, with [babashka](https://github.com/babashka/babashka#installation)
1.12 or newer and curl:

    curl -fsSL https://raw.githubusercontent.com/sstoehrm/dingsbums/main/install.sh | bash

It puts the latest release into `~/.dingsbums` and the `dingsbums` command
into `~/.local/bin`. Or, with [bbin](https://github.com/babashka/bbin):

    bbin install https://github.com/sstoehrm/dingsbums/releases/latest/download/dingsbums.jar

Both write `~/.local/bin/dingsbums`, so use one or the other. Then:

    dingsbums           # http://localhost:8080
    dingsbums 9000      # another port
    dingsbums update    # install the latest release
    dingsbums --version

dingsbums listens on 127.0.0.1 only. To let others join, put a reverse
proxy in front of it (it works at `/` or under a path), or for a quick
share forward the port: `ssh -L 8080:localhost:8080 <your-host>`.

### As a service on a server

`bb dist` (in a checkout, see [Development](#development)) builds
`dist/dingsbums-<version>-linux-amd64/`: a static babashka, the jar and a
service installer. The server needs no internet access and no babashka. Copy the
folder over, then:

    sudo ./install.sh [port]    # default: the port it had, else 8080

It installs into `/opt/dingsbums` and runs `dingsbums.service` (systemd,
`DynamicUser`, started at boot, restarted when it stops). Running it again
redeploys. `DINGSBUMS_ARCH=aarch64 bb dist` builds for arm64.

Behind Caddy under `/dingsbums/`:

    example.com {
        redir /dingsbums /dingsbums/
        handle_path /dingsbums/* {
            reverse_proxy 127.0.0.1:8080
        }
    }

The `redir` matters: without the trailing slash the page's relative URLs
miss the prefix.

## Boards from Claude Code

This repo is a [Claude Code](https://claude.com/claude-code) plugin
marketplace. Its `dingsbums` plugin has a
[board skill](plugins/dingsbums/skills/board/SKILL.md) that prepares a
board for you: ask for "a retro for six people with a dot vote" or "an
effort × impact workshop", and it writes a `.tar` you load with **Import**.
Import replaces what is on the board, so use a fresh session.

Install it in Claude Code:

    /plugin install dingsbums --marketplace sstoehrm/dingsbums

Before Claude Code 2.1.275, in two steps:

    /plugin marketplace add sstoehrm/dingsbums
    /plugin install dingsbums@dingsbums

Or from a shell: `claude plugin marketplace add sstoehrm/dingsbums --sparse
.claude-plugin plugins` (the sparse checkout skips the app) and `claude
plugin install dingsbums@dingsbums`. The plugin's version is the dingsbums
release it comes with; `/plugin update dingsbums` gets the next one.

Packing a board needs babashka and the dingsbums jar, which
[install.sh](#installation) puts in `~/.dingsbums/dingsbums.jar` (any
`dingsbums.jar` from the [releases](https://github.com/sstoehrm/dingsbums/releases)
works too; in a checkout the skill uses `src/`). Dots, counting boxes and
scales need a release newer than v0.3.0, and sticky votes, owners and
hidden votes v0.6.0 or newer, and who voted on a sticky note (`:votes`)
v0.9.0 or newer, for packing and on the server you import into.

## Development

Needs babashka, Node.js with npm, and a JDK 25 or newer (for the frontend
build).

    git clone https://github.com/sstoehrm/dingsbums.git
    cd dingsbums
    npm install
    bb build          # frontend release build into public/js
    bb server         # http://localhost:8080 (bb server <port> for another)

With hot reload: `bb server` plus `npx shadow-cljs watch app` (bb serves
public/).

Tests:

    bb test           # backend
    npm test          # frontend
    bb jar:smoke      # builds the release jar and runs it the way bbin does
    bb dist           # the offline service folder (downloads a static bb)

CI also lints with clj-kondo and runs the vulnerability gate on every PR,
every push to main and daily, see
[.github/actions/vuln-gate](.github/actions/vuln-gate/README.md).

Releasing: `bb release vX.Y.Z` on a clean main that matches origin tags and
pushes; the tag's workflow tests, builds `dingsbums.jar` and publishes the
GitHub release. The Claude Code plugin is released with it: set
`plugins/dingsbums/.claude-plugin/plugin.json`'s version to X.Y.Z in a PR
first (the task refuses otherwise), so `/plugin update` offers it.

## Privacy

dingsbums has no accounts, analytics, cookies or connection logs. A board
holds whatever its participants put on it, only in the server's memory, until
the session ends (15 minutes after the last participant leaves). The name you
give, your pointer position and your selection go to the server and to the
others on the board while you are connected, and are dropped when you leave,
except your name in the history. The board keeps, per element, who changed it and when (the name and the
time of each change); that history lasts as long as the board and goes into an
export, so whoever gets an exported file sees those names and times too.
Your browser keeps your name, theme, hand-mode, mark and timer choices in its local
storage, and a random voter id that tells your dots, sticky notes and votes
from others' (it goes with each one you place and each like or dislike you
give, and into an export); nothing else is stored. Whoever runs the server, and any reverse proxy in front of it, can log
visitors' IP addresses; that is their setup, not dingsbums's.

## Security

Report vulnerabilities privately, see [SECURITY.md](SECURITY.md).

## License

The code is MIT, see [LICENSE](LICENSE). The logo and icons
(`public/icons/`) and the docs in `docs/` (the demo included) are
[CC-BY-4.0](LICENSES/CC-BY-4.0.txt); [REUSE.toml](REUSE.toml) maps the paths.
Third-party components and palettes:
[THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md).

## Tools used

- [babashka](https://babashka.org) with its built-in
  [http-kit](https://github.com/http-kit/http-kit): the backend.
- [ClojureScript](https://clojurescript.org) and
  [shadow-cljs](https://github.com/thheller/shadow-cljs): the frontend build.
- [hammer](https://github.com/sstoehrm/hammer): UI library (events, components,
  the Canvas 2D board, WebSocket tubes).
- [simpleviz](https://github.com/sstoehrm/simpleviz): the colour themes.
- [Claude Code](https://claude.com/claude-code) with
  [superpowers](https://github.com/obra/superpowers): built with.
