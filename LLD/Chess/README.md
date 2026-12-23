# Chess — Low Level Design

A beginner-friendly, single-file Java implementation of a two-player chess game. The goal is to demonstrate how to identify entities, assign responsibilities, model rules and keep the game extensible.

## 1. Problem statement

Design a chess game for two players on a standard 8×8 board. White moves first. Players alternate turns until checkmate or stalemate.

## 2. Functional requirements

1. Create two players: one White and one Black.
2. Set up the standard 32 pieces on 64 squares.
3. Allow a player to move only their own piece.
4. Validate each piece's movement and prevent pieces from jumping over blockers (except Knights).
5. Prevent a move that leaves the moving player's King in check.
6. Support captures, castling, en passant and pawn promotion.
7. Detect check, checkmate and stalemate.
8. Reject moves after the game has finished.

## 3. Non-functional requirements

- Maintainability: each class has one clear responsibility.
- Extensibility: adding a game variant should not require rewriting every piece.
- Correctness: centralize move validation and game-state transitions.
- Testability: piece movement, board operations and game rules can be tested independently.

## 4. Out of scope

Chess clocks, resignation, draw offers, threefold repetition, the 50-move rule, persistence, online multiplayer, matchmaking, AI, tournament administration and complete algebraic notation. The implementation is an educational model, not a tournament-certified chess engine.

## 5. How to identify the classes

Start with the requirements and extract nouns. Then ask whether each noun has identity/state, owns data, or has a distinct responsibility.

| Candidate | Class/type? | Reason |
|---|---|---|
| Game | Entity / aggregate root | Owns turn, status, board and the use case of making a move |
| Board | Domain object | Owns the 8×8 piece arrangement |
| Player | Entity | Has identity (name) and a color |
| Piece | Abstract class | Common state and contract for all chess pieces |
| King, Queen, Rook, Bishop, Knight, Pawn | Concrete classes | Each has different movement geometry |
| Position | Value object | A row/column coordinate; equality is based on its values |
| Move | Value object / command | Captures the player's move intent |
| Color, PieceType, GameStatus | Enums | A fixed set of values, not entities |
| MoveValidator | Possible separate service | Can be extracted if validation becomes too large |
| ChessClock | Future entity/service | Needed only if timed games are in scope |

**Important interview point:** don't create a class for every noun. A Square class is optional; in this implementation, Position plus the Board array is enough. A MoveHistory class is also a future extension, not a requirement for the current scope.

## 6. Class responsibilities

- **Game:** entry point for gameplay. Checks whose turn it is, validates a move, applies it, switches turns and updates the game status.
- **Board:** initializes and stores pieces, finds the King and prints the board. It does not decide whether a move is legal.
- **Piece:** stores color, type and whether it has moved. Defines the polymorphic movement-shape contract.
- **King / Queen / Rook / Bishop / Knight / Pawn:** implement their movement geometry.
- **Player:** stores player name and assigned color.
- **Position:** immutable coordinate with value-based equality.
- **Move:** immutable description of from-square, to-square and optional promotion choice.

### Why is Piece abstract?

All pieces share color, type and moved state, but movement differs. Game can work with the Piece abstraction while each subtype supplies its movement shape. This is inheritance plus runtime polymorphism.

### Why is Move a separate class?

A move is more than two method parameters. It may carry promotion choice and can later carry metadata such as notation, timestamp, captured piece or move number. It also makes validation and testing easier.

## 7. Relationships

- Game has one Board.
- Game has two Player objects.
- Board contains zero or more Piece objects in its 64 cells.
- Piece is a King, Queen, Rook, Bishop, Knight or Pawn.
- Move references two Position value objects.

## 8. Move-validation flow

1. Confirm the game is active.
2. Confirm the source square contains a piece belonging to the current player.
3. Confirm the destination is on the board and does not contain a friendly piece.
4. Check the piece's movement geometry.
5. Check path obstruction for sliding pieces (Rook, Bishop and Queen).
6. Apply special-move checks: castling, en passant and promotion.
7. Simulate the move and verify that the moving player's King is not attacked.
8. Apply the move, switch the turn and determine whether the next player is in check, checkmated or stalemated.

The important separation is: **piece movement shape is not the same as a legal chess move**. For example, a King may move one square geometrically, but that square may be attacked. Game checks the complete rule.

## 9. Special rules modelled

- **Castling:** King and eligible Rook must not have moved; squares between them must be empty; King cannot be in check or cross/land on an attacked square.
- **En passant:** a pawn may capture the opposing pawn that just advanced two squares, but only on the immediately following move.
- **Promotion:** a pawn reaching the last rank becomes a Queen by default; callers may explicitly choose Queen, Rook, Bishop or Knight.
- **Check:** the current player's King is attacked.
- **Checkmate:** the King is attacked and the player has no legal move.
- **Stalemate:** the King is not attacked but the player has no legal move.

The rules for checkmate and stalemate follow the core FIDE Laws of Chess. See [FIDE Laws of Chess](https://handbook.fide.com/chapter/E012023).

## 10. Design principles and patterns

| Principle / pattern | Where | Why |
|---|---|---|
| Encapsulation | Board, Piece, Game | State is changed through controlled methods |
| Inheritance | Piece subclasses | Reuse common piece state |
| Polymorphism | canMoveShape() | Different pieces provide their own movement geometry |
| Value Object | Position, Move | Immutable data with clear meaning |
| Aggregate Root | Game | One place controls state transitions and protects invariants |
| Single Responsibility | Board vs Game | Board stores; Game enforces rules and orchestrates play |

No Strategy or Observer pattern is forced into this small design. If variants or external consumers are introduced, they become useful extension points.

## 11. Run the example

Requires a JDK.

    cd LLD/Chess
    javac Main.java
    java Main

The demo plays Scholar's Mate:

    1. e4 e5
    2. Bc4 Nc6
    3. Qh5 Nf6
    4. Qxf7#

Expected final status: WHITE_WON.

## 12. Interview follow-up questions and answers

### Q1. Why is Game responsible for validating a move instead of Board?
Board is a data structure that owns piece placement. Game owns business rules such as turns, check, checkmate and legal state transitions. Mixing them makes Board hard to reuse and test.

### Q2. Why do we need both Piece.canMoveShape() and Game.isLegalMove()?
The piece method checks geometry only. Full legality also depends on blockers, friendly pieces, whose turn it is, King safety and special rules. A Knight's shape is valid even when the destination would expose its King; Game must reject that move.

### Q3. Why use an abstract Piece class instead of an interface?
All pieces share state (color, type, moved) and common behavior. An abstract class avoids duplicating that state. An interface would be useful if multiple unrelated hierarchies needed to promise a movement contract.

### Q4. What is polymorphism here?
Game holds a Piece reference and invokes canMoveShape(). The runtime object decides whether it moves like a Knight, Bishop, Rook, etc. Adding another piece type can be done by adding a subtype, subject to extending the rules where needed.

### Q5. Why is Position a value object?
Two positions with the same row and column represent the same square. They have no independent identity, so equality and hash code are based on their values.

### Q6. How would you add move history and undo?
Introduce MoveRecord containing the move, captured piece, previous en-passant target, castling/moved flags, promotion details and previous status. Game maintains a stack/deque of records. Undo restores the exact prior state. Avoid trying to reverse a move from only its from/to coordinates.

### Q7. How would you support undo without copying the whole board?
Record the minimal state changed by each move (source, destination, captured square/piece, rook movement for castling, promotion replacement, previous flags and en-passant target). Apply the inverse record when undoing.

### Q8. How would you add a ChessClock?
Create a ChessClock class with remaining time per color, active side and last-start timestamp. Game starts/stops the appropriate clock after a valid move. Inject a Clock abstraction for deterministic tests.

### Q9. How would you support online multiplayer?
Keep Game as the domain model but add an application/API layer. Persist game state and move records, authenticate players, validate that the request belongs to the current player, and use optimistic locking/version numbers to prevent two concurrent moves from both succeeding.

### Q10. What if legal move validation becomes too large?
Extract a MoveValidator or rule-specific collaborators (for example CastlingRule, PawnRule, KingSafetyValidator). Keep Game as the coordinator and avoid one giant class. Do not split prematurely while the requirements are small.

### Q11. How would you add AI?
Define a MoveProvider interface. A human move provider receives input; an AI provider evaluates legal moves and chooses one. Both submit a Move to the same Game.makeMove() method, so AI cannot bypass validation.

### Q12. How would you test this design?
Unit-test each piece's movement geometry, blocked paths, turn ownership, self-check prevention, captures, castling restrictions, en passant expiry, promotion choices, checkmate, stalemate and rejection of moves after game completion. Add scenario tests for full games.

### Q13. Why is the game status an enum?
The status is a small, fixed set of mutually exclusive states. It does not need its own identity or lifecycle. If each state later gains substantial behavior, the State pattern could be considered.

### Q14. What are the limitations of this implementation?
It is a single-process teaching example. It does not implement clocks, repetition/50-move draw claims, persistence, network concurrency, AI or all tournament procedures. A production system needs tests against a trusted chess rules engine and authoritative rule coverage.

## 13. Suggested next improvements

1. Add MoveRecord and undo/redo.
2. Add full move history and algebraic notation.
3. Add draw rules (threefold repetition, 50-move rule and insufficient material).
4. Add ChessClock and timeout handling.
5. Add repository persistence and a REST API.
6. Add a MoveProvider strategy for human vs AI play.
