import java.util.*;

/*
 * CHESS LLD - SIMPLE VERSION
 *
 * Scope:
 * - Two players, an 8x8 board, standard piece setup and alternating turns.
 * - Piece movement, captures and blocking pieces on sliding paths.
 * - Knight can jump over pieces.
 *
 * Kept out intentionally to keep this first LLD easy to understand:
 * check/checkmate, castling, en passant, promotion, clocks, undo, persistence and online play.
 *
 * Design patterns:
 * 1. Strategy: each piece receives a MovementStrategy. Game does not need
 *    a large switch statement to know how each piece moves.
 * 2. Simple Factory: PieceFactory creates the correct Piece + strategy.
 * 3. Board Composition: Board contains 64 Block objects; each Block stores
 *    zero or one Piece.
 *
 * Run:
 *   javac Main.java
 *   java Main
 */

enum Color {
    WHITE, BLACK;
    Color opposite() { return this == WHITE ? BLACK : WHITE; }
}

enum PieceType { KING, QUEEN, ROOK, BISHOP, KNIGHT, PAWN }

// A player has a name and controls exactly one color.
class Player {
    private final String name;
    private final Color color;

    Player(String name, Color color) {
        this.name = name;
        this.color = color;
    }

    String getName() { return name; }
    Color getColor() { return color; }
}

// Immutable board coordinate. row 0 is rank 8; column 0 is file a.
class Position {
    final int row;
    final int col;

    Position(int row, int col) {
        this.row = row;
        this.col = col;
    }

    boolean isInsideBoard() {
        return row >= 0 && row < 8 && col >= 0 && col < 8;
    }

    @Override
    public boolean equals(Object obj) {
        if (!(obj instanceof Position)) return false;
        Position other = (Position) obj;
        return row == other.row && col == other.col;
    }

    @Override
    public int hashCode() {
        return Objects.hash(row, col);
    }

    @Override
    public String toString() {
        return "" + (char) ('a' + col) + (8 - row);
    }
}


/*
 * A Block represents ONE square on the chessboard.
 * The board has 64 Blocks, but a Block may contain no Piece (null)
 * or exactly one Piece.
 */
class Block {
    private final Position position;
    private Piece piece; // null means this square is empty

    Block(Position position) {
        this.position = position;
    }

    Position getPosition() { return position; }
    Piece getPiece() { return piece; }
    void setPiece(Piece piece) { this.piece = piece; }

    boolean isEmpty() {
        return piece == null;
    }
}

/*
 * STRATEGY PATTERN:
 * Each concrete strategy contains the movement rule for one piece type.
 * Game calls the same method without knowing which strategy is attached.
 */
interface MovementStrategy {
    boolean canMove(Piece piece, Board board, Position from, Position to);
}

class KingMovementStrategy implements MovementStrategy {
    public boolean canMove(Piece p, Board b, Position from, Position to) {
        return Math.max(Math.abs(to.row - from.row), Math.abs(to.col - from.col)) == 1;
    }
}

class QueenMovementStrategy implements MovementStrategy {
    public boolean canMove(Piece p, Board b, Position from, Position to) {
        int dr = Math.abs(to.row - from.row);
        int dc = Math.abs(to.col - from.col);
        return (dr == dc || from.row == to.row || from.col == to.col)
                && b.isPathClear(from, to);
    }
}

class RookMovementStrategy implements MovementStrategy {
    public boolean canMove(Piece p, Board b, Position from, Position to) {
        boolean straight = from.row == to.row || from.col == to.col;
        return straight && b.isPathClear(from, to);
    }
}

class BishopMovementStrategy implements MovementStrategy {
    public boolean canMove(Piece p, Board b, Position from, Position to) {
        boolean diagonal = Math.abs(to.row - from.row) == Math.abs(to.col - from.col);
        return diagonal && b.isPathClear(from, to);
    }
}

class KnightMovementStrategy implements MovementStrategy {
    public boolean canMove(Piece p, Board b, Position from, Position to) {
        int dr = Math.abs(to.row - from.row);
        int dc = Math.abs(to.col - from.col);
        return dr * dc == 2; // Knight jumps; no path check is needed.
    }
}

class PawnMovementStrategy implements MovementStrategy {
    public boolean canMove(Piece piece, Board board, Position from, Position to) {
        int direction = piece.getColor() == Color.WHITE ? -1 : 1;
        int rowDiff = to.row - from.row;
        int colDiff = Math.abs(to.col - from.col);
        Piece destination = board.getPiece(to);

        // Pawns move straight only into an empty square.
        if (colDiff == 0 && destination == null) {
            if (rowDiff == direction) return true;

            // A pawn may move two squares only from its starting row,
            // and only if both squares are empty.
            int startingRow = piece.getColor() == Color.WHITE ? 6 : 1;
            Position middle = new Position(from.row + direction, from.col);
            return from.row == startingRow && rowDiff == 2 * direction
                    && board.getPiece(middle) == null;
        }

        // Pawns capture diagonally by one square.
        return colDiff == 1 && rowDiff == direction
                && destination != null && destination.getColor() != piece.getColor();
    }
}

// Piece holds common data and delegates movement to its strategy.
class Piece {
    private final PieceType type;
    private final Color color;
    private final MovementStrategy movementStrategy;

    Piece(PieceType type, Color color, MovementStrategy movementStrategy) {
        this.type = type;
        this.color = color;
        this.movementStrategy = movementStrategy;
    }

    PieceType getType() { return type; }
    Color getColor() { return color; }

    boolean canMove(Board board, Position from, Position to) {
        return movementStrategy.canMove(this, board, from, to);
    }

    String getSymbol() {
        String symbol;
        switch (type) {
            case KING: symbol = "K"; break;
            case QUEEN: symbol = "Q"; break;
            case ROOK: symbol = "R"; break;
            case BISHOP: symbol = "B"; break;
            case KNIGHT: symbol = "N"; break;
            default: symbol = "P";
        }
        return color == Color.WHITE ? symbol : symbol.toLowerCase();
    }
}

// SIMPLE FACTORY PATTERN:
// Creation details stay in one place instead of spreading through Board/Game.
class PieceFactory {
    static Piece create(PieceType type, Color color) {
        switch (type) {
            case KING: return new Piece(type, color, new KingMovementStrategy());
            case QUEEN: return new Piece(type, color, new QueenMovementStrategy());
            case ROOK: return new Piece(type, color, new RookMovementStrategy());
            case BISHOP: return new Piece(type, color, new BishopMovementStrategy());
            case KNIGHT: return new Piece(type, color, new KnightMovementStrategy());
            case PAWN: return new Piece(type, color, new PawnMovementStrategy());
            default: throw new IllegalArgumentException("Unsupported piece: " + type);
        }
    }
}

// Board owns 64 Block objects. Each Block represents one square.
class Board {
    private final Block[][] blocks = new Block[8][8];

    Board() {
        // First create all 64 squares. They are empty until pieces are placed.
        for (int row = 0; row < 8; row++) {
            for (int col = 0; col < 8; col++) {
                blocks[row][col] = new Block(new Position(row, col));
            }
        }
        setup();
    }

    Block getBlock(Position position) {
        if (!position.isInsideBoard()) return null;
        return blocks[position.row][position.col];
    }

    Piece getPiece(Position position) {
        Block block = getBlock(position);
        return block == null ? null : block.getPiece();
    }

    void setPiece(Position position, Piece piece) {
        Block block = getBlock(position);
        if (block == null) throw new IllegalArgumentException("Position is outside the board");
        block.setPiece(piece);
    }

    void movePiece(Position from, Position to) {
        Piece piece = getPiece(from);
        setPiece(to, piece); // Replaces an opponent piece when capturing.
        setPiece(from, null);
    }

    // Checks squares between source and destination (not including endpoints).
    boolean isPathClear(Position from, Position to) {
        int rowStep = Integer.compare(to.row, from.row);
        int colStep = Integer.compare(to.col, from.col);
        int row = from.row + rowStep;
        int col = from.col + colStep;

        while (row != to.row || col != to.col) {
            if (!blocks[row][col].isEmpty()) return false;
            row += rowStep;
            col += colStep;
        }
        return true;
    }

    private void setup() {
        PieceType[] backRow = {
                PieceType.ROOK, PieceType.KNIGHT, PieceType.BISHOP, PieceType.QUEEN,
                PieceType.KING, PieceType.BISHOP, PieceType.KNIGHT, PieceType.ROOK
        };

        for (int col = 0; col < 8; col++) {
            setPiece(new Position(0, col), PieceFactory.create(backRow[col], Color.BLACK));
            setPiece(new Position(1, col), PieceFactory.create(PieceType.PAWN, Color.BLACK));
            setPiece(new Position(6, col), PieceFactory.create(PieceType.PAWN, Color.WHITE));
            setPiece(new Position(7, col), PieceFactory.create(backRow[col], Color.WHITE));
        }
    }

    void printBoard() {
        System.out.println("  a b c d e f g h");
        for (int row = 0; row < 8; row++) {
            System.out.print((8 - row) + " ");
            for (int col = 0; col < 8; col++) {
                Piece piece = blocks[row][col].getPiece();
                System.out.print((piece == null ? "." : piece.getSymbol()) + " ");
            }
            System.out.println(8 - row);
        }
        System.out.println("  a b c d e f g h");
    }
}

// Game coordinates the use case: turn check -> move validation -> board update -> switch turn.
class Game {
    private final Board board = new Board();
    private final Player whitePlayer;
    private final Player blackPlayer;
    private Color currentTurn = Color.WHITE;

    Game(Player whitePlayer, Player blackPlayer) {
        if (whitePlayer.getColor() != Color.WHITE || blackPlayer.getColor() != Color.BLACK) {
            throw new IllegalArgumentException("Provide White player first and Black player second");
        }
        this.whitePlayer = whitePlayer;
        this.blackPlayer = blackPlayer;
    }

    void makeMove(Position from, Position to) {
        if (!from.isInsideBoard() || !to.isInsideBoard()) {
            throw new IllegalArgumentException("Position is outside the board");
        }

        Piece piece = board.getPiece(from);
        if (piece == null) throw new IllegalArgumentException("No piece at source position");
        if (piece.getColor() != currentTurn) throw new IllegalArgumentException("It is not your turn");

        Piece destination = board.getPiece(to);
        if (destination != null && destination.getColor() == currentTurn) {
            throw new IllegalArgumentException("You cannot capture your own piece");
        }

        if (!piece.canMove(board, from, to)) {
            throw new IllegalArgumentException("Invalid movement for " + piece.getType());
        }

        board.movePiece(from, to);
        currentTurn = currentTurn.opposite();
        System.out.println("Move successful. Next turn: " + currentTurn);
    }

    void printBoard() {
        board.printBoard();
    }
}

public class Main {
    public static void main(String[] args) {
        Player white = new Player("Alice", Color.WHITE);
        Player black = new Player("Bob", Color.BLACK);

        Game game = new Game(white, black);
        game.printBoard();

        // Example: White pawn e2 -> e4, then Black pawn e7 -> e5.
        game.makeMove(new Position(6, 4), new Position(4, 4));
        game.makeMove(new Position(1, 4), new Position(3, 4));

        // White Knight g1 -> f3.
        game.makeMove(new Position(7, 6), new Position(5, 5));
        game.printBoard();
    }
}
