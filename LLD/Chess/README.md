# Chess LLD — Simple Version

A beginner-friendly, single-file Java design for a two-player chess game. This version intentionally focuses on the main LLD concepts instead of implementing every official chess rule.

## 1. Requirements

### In scope
1. Two players: White and Black.
2. An 8×8 board with the standard starting pieces.
3. Players take turns, with White moving first.
4. Each piece follows its basic movement rule.
5. Sliding pieces cannot jump over other pieces.
6. A player can capture an opponent's piece but cannot capture their own.
7. A Knight can jump over pieces.

### Out of scope for this beginner version
Check/checkmate, castling, en passant, pawn promotion, stalemate/draw rules, clocks, undo, persistence, online multiplayer and AI.

> Interview note: say clearly that this is a simplified chess LLD. It demonstrates object modelling and patterns; it is not a complete chess rules engine.

## 2. How to identify the classes

Extract nouns from the requirements, then decide whether each needs its own responsibility.

| Candidate | Design choice | Why? |
|---|---|---|
| Game | Class | Controls turns and coordinates a move |
| Board | Class | Owns 64 Block objects and sets up the pieces |
| Block | Class | Represents one square; stores its Position and zero or one Piece |
| Player | Class | Stores player name and color |
| Piece | Class | Stores common piece data and its movement strategy |
| Position | Value object | Represents a row/column coordinate |
| MovementStrategy | Interface | Common contract for different movement rules |
| KingMovementStrategy, etc. | Strategy implementations | Each class contains one piece's movement rule |
| PieceFactory | Factory | Creates a Piece with the correct movement strategy |
| Color, PieceType | Enums | Fixed set of values, not separate entities |

**Why not create separate King, Queen, Rook classes?** In this simple version, all pieces have the same data. Their changing behavior is represented by MovementStrategy, so one Piece class is enough.

## 3. Class responsibilities

- **Game:** checks whose turn it is, validates the requested move, updates the board and switches turns.
- **Board:** creates and owns 64 Block objects, initializes the starting position, checks whether a sliding path is clear and prints the board.
- **Block:** represents one square on the board. It stores its Position and either one Piece or null when empty. It does not decide whether a move is legal.
- **Player:** represents a player and the color they control.
- **Piece:** stores type, color and the strategy used to validate movement.
- **MovementStrategy:** defines the movement contract.
- **Concrete strategies:** implement King, Queen, Rook, Bishop, Knight and Pawn movement.
- **PieceFactory:** creates the correct piece and attaches its movement strategy.
- **Position:** represents a square using row and column.

## 4. Design patterns used

### Pattern 1: Strategy

**Problem:** Every chess piece moves differently. If we put all movement rules inside Game using a large switch statement, the Game class becomes difficult to maintain.

**Solution:** Define one common interface, MovementStrategy, and create one implementation for each piece.

Example:

    interface MovementStrategy {
        boolean canMove(Piece piece, Board board, Position from, Position to);
    }

    class KnightMovementStrategy implements MovementStrategy {
        public boolean canMove(Piece piece, Board board, Position from, Position to) {
            int rowDiff = Math.abs(to.row - from.row);
            int colDiff = Math.abs(to.col - from.col);
            return rowDiff * colDiff == 2;
        }
    }

**How it works:** Piece has a MovementStrategy. When Game asks the piece whether it can move, the piece delegates to its strategy. Game does not need to know whether the piece is a Knight or Bishop to call the common method.

**Real-world analogy:** A navigation app can choose a Car, Bike or Walking route. The caller uses the same interface, while each strategy calculates the route differently.

**Interview answer:** Strategy lets us change or add movement behavior without adding more conditional logic to Game.

### Pattern 2: Simple Factory

**Problem:** We need to create six kinds of pieces, each with the correct movement strategy.

**Solution:** PieceFactory.create(type, color) centralizes object creation and attaches the correct strategy.

**Real-world analogy:** A coffee machine receives the selected coffee type and creates the correct drink. The caller does not need to know all construction details.

**Interview answer:** Factory centralizes creation logic. If we add a new piece type, we update the factory and provide its strategy.

## 5. How a move works

1. Player asks to move a piece from one position to another.
2. Game checks that both positions are on the board.
3. Game checks that the source contains a piece of the current player's color.
4. Game checks that the destination is not occupied by the player's own piece.
5. Game asks the piece's strategy whether that movement is valid.
6. The strategy checks its movement rule and, where needed, asks Board whether the path is clear.
7. Board moves the piece; an opponent piece on the destination is captured.
8. Game switches the turn.

## 6. Important design decisions

### Why does Game not contain every movement rule?
Game coordinates the use case. MovementStrategy owns the piece-specific rule. This keeps Game small and demonstrates the Strategy pattern.

### Why does Board contain Block objects?
A chessboard has 64 squares, not 64 pieces. Board creates a 2D array of 64 Block objects. Each Block represents one square and stores zero or one Piece. At the beginning of a standard game, 32 Blocks contain pieces and 32 are empty.

### Why keep Block simple?
Block stores square data (its Position and current Piece). It does not decide whether a move is legal. Game coordinates a move, the Piece delegates movement rules to its strategy, and Board checks the path between squares. This keeps responsibilities separate.

### Why does Board check the path?
Board owns the square arrangement, so it is the natural place to answer whether intermediate squares are occupied. It does not decide whose turn it is.

### Why is Position a separate class?
Passing a Position is clearer than passing unrelated row and column integers everywhere. It also gives us one place for board-boundary checks and value equality.

### Why is PieceFactory separate?
The Game and Board should not need to know which strategy object must be paired with each piece type.

## 7. Run the code

Requires a JDK. From this folder:

    javac Main.java
    java Main

The demo performs:
- White pawn: e2 to e4
- Black pawn: e7 to e5
- White Knight: g1 to f3

## 8. Interview follow-up questions

### Q1. Which design patterns have you used?
Strategy for piece movement and Simple Factory for creating pieces with the correct strategy.

### Q2. Why Strategy instead of inheritance for every piece?
The pieces share the same basic data (type and color). Their movement behavior varies. Composition with a strategy keeps that behavior separate and makes it easy to replace or extend. Inheritance is also a valid design, but this implementation uses Strategy to demonstrate interchangeable behavior.

### Q3. Why does Piece contain a MovementStrategy?
This is composition: a Piece has a movement behavior. It delegates the movement check instead of implementing every rule itself.

### Q4. What happens if we add a new piece?
Create a new MovementStrategy implementation and add its creation mapping to PieceFactory. Game can continue using the same MovementStrategy interface.

### Q5. Why is PieceFactory not a full GoF Factory Method?
It is a Simple Factory: one factory method selects and creates an object. It is useful, but it is not the formal Factory Method pattern with creator subclasses.

### Q6. Why does Game validate the turn?
Turn is game-level state, not a property of an individual piece or board square. Game coordinates the full use case.

### Q7. What is the difference between Strategy and Factory?
Strategy chooses how behavior is performed. Factory centralizes how an object is created. In this design, the factory attaches the right movement strategy to a new piece.

### Q8. How would you add check and checkmate?
Add a King-safety validation step in Game. Before accepting a move, temporarily apply it, check whether the moving player's King is attacked, and reject it if so. Then generate all legal moves for the opponent to distinguish checkmate from check. Keep this as a separate next step rather than mixing it into the beginner implementation.

### Q9. Where would you add castling, en passant and promotion?
Add special-move handling in a separate rule/validator component once the basic movement design is clear. Avoid making every strategy responsible for the entire game state.

### Q10. How would you support online games?
Add an API/application layer and persist the game state. Validate the player identity and turn on the server. Use a database version or optimistic locking to prevent simultaneous moves from overwriting each other.

### Q11. How would you unit-test this design?
Test each strategy independently (for example, Knight L-shape, Rook straight-line, Bishop diagonal), then test Game rules such as wrong player's turn, capturing an opponent piece, rejecting a friendly-piece destination and blocked paths.

### Q12. Why create a Block class instead of storing Piece[][] directly?
Piece[][] is a simpler valid design when a square has no independent data or behavior. Here, Block makes each square explicit and stores its Position and optional Piece. Board therefore contains 64 Blocks, not 64 Pieces.

### Q13. Does every Block contain a Piece?
No. Every Block exists as a square, but its Piece reference can be null. At the beginning, 32 Blocks contain pieces and 32 Blocks are empty.

## 9. Future improvements

Add these one at a time after understanding the current design:
1. Check and King safety.
2. Checkmate and stalemate.
3. Castling, en passant and pawn promotion.
4. Move history and undo.
5. Chess clock.
6. Persistence and online multiplayer.
