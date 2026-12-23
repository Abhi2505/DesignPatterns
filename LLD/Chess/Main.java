import java.util.*;

/*
 * CHESS - LOW LEVEL DESIGN (educational, single-JVM implementation)
 *
 * Functional requirements:
 * 1. Two players (White and Black) play alternately on an 8x8 board.
 * 2. Each side starts with 16 pieces; each piece follows its movement rules.
 * 3. A move must stay on the board, follow piece movement, not jump blockers
 *    (except a Knight), and may not leave the moving player's King in check.
 * 4. Support captures, castling, en passant and pawn promotion.
 * 5. Detect check, checkmate and stalemate. A finished game rejects further moves.
 *
 * Out of scope: clocks, resign/draw offers, threefold repetition, 50-move rule,
 * persistence, network play, matchmaking, AI, notation/FEN import and tournament rules.
 * This is a teaching model, not a tournament-certified chess engine.
 *
 * Design:
 * - Piece subclasses own movement geometry (polymorphism).
 * - Board owns the 64 squares and piece placement.
 * - Move is an immutable command/value object describing one attempted move.
 * - Game is the aggregate/root: validates turns and legal moves, applies special
 *   rules, updates state and decides whether the game has ended.
 * - Player identifies a side; Color and GameStatus are enums.
 *
 * Run: javac Main.java && java Main
 */

enum Color {
    WHITE, BLACK;
    Color opposite() { return this == WHITE ? BLACK : WHITE; }
}

enum GameStatus { ACTIVE, CHECK, WHITE_WON, BLACK_WON, STALEMATE }
enum PieceType { KING, QUEEN, ROOK, BISHOP, KNIGHT, PAWN }

// A player is deliberately small: identity + the color they control.
final class Player {
    private final String name;
    private final Color color;
    Player(String name, Color color) {
        if (name == null || name.trim().isEmpty() || color == null)
            throw new IllegalArgumentException("Player name and color are required");
        this.name = name; this.color = color;
    }
    String getName() { return name; }
    Color getColor() { return color; }
}

// Board coordinates are zero-based: row 0 is rank 8, column 0 is file a.
final class Position {
    final int row, col;
    Position(int row, int col) { this.row = row; this.col = col; }
    boolean isOnBoard() { return row >= 0 && row < 8 && col >= 0 && col < 8; }
    @Override public boolean equals(Object o) {
        if (!(o instanceof Position)) return false;
        Position p = (Position) o; return row == p.row && col == p.col;
    }
    @Override public int hashCode() { return Objects.hash(row, col); }
    @Override public String toString() { return "" + (char)('a' + col) + (8 - row); }
}

// Move contains only the player's intent. Game determines whether it is legal.
final class Move {
    final Position from, to;
    final PieceType promotion; // null unless a pawn is promoted
    Move(Position from, Position to) { this(from, to, null); }
    Move(Position from, Position to, PieceType promotion) {
        if (from == null || to == null) throw new IllegalArgumentException("Move squares are required");
        this.from = from; this.to = to; this.promotion = promotion;
    }
}

abstract class Piece {
    private final Color color;
    private final PieceType type;
    private boolean moved;
    Piece(Color color, PieceType type) { this.color = color; this.type = type; }
    Color getColor() { return color; }
    PieceType getType() { return type; }
    boolean hasMoved() { return moved; }
    void markMoved() { moved = true; }
    void setMoved(boolean moved) { this.moved = moved; } // used only when undoing a simulated move

    // Subclasses implement movement shape. Game separately checks path and King safety.
    abstract boolean canMoveShape(Position from, Position to);
    abstract Piece copy();

    String symbol() {
        String letter;
        switch (type) {
            case KING: letter="K"; break; case QUEEN: letter="Q"; break;
            case ROOK: letter="R"; break; case BISHOP: letter="B"; break;
            case KNIGHT: letter="N"; break; default: letter="P";
        }
        return color == Color.WHITE ? letter : letter.toLowerCase();
    }
}

final class King extends Piece {
    King(Color c) { super(c, PieceType.KING); }
    boolean canMoveShape(Position f, Position t) { return Math.max(Math.abs(f.row-t.row), Math.abs(f.col-t.col)) == 1; }
    Piece copy() { King p = new King(getColor()); p.setMoved(hasMoved()); return p; }
}
final class Queen extends Piece {
    Queen(Color c) { super(c, PieceType.QUEEN); }
    boolean canMoveShape(Position f, Position t) {
        int dr=Math.abs(f.row-t.row), dc=Math.abs(f.col-t.col); return dr==dc || f.row==t.row || f.col==t.col;
    }
    Piece copy() { Queen p = new Queen(getColor()); p.setMoved(hasMoved()); return p; }
}
final class Rook extends Piece {
    Rook(Color c) { super(c, PieceType.ROOK); }
    boolean canMoveShape(Position f, Position t) { return f.row==t.row || f.col==t.col; }
    Piece copy() { Rook p = new Rook(getColor()); p.setMoved(hasMoved()); return p; }
}
final class Bishop extends Piece {
    Bishop(Color c) { super(c, PieceType.BISHOP); }
    boolean canMoveShape(Position f, Position t) { return Math.abs(f.row-t.row)==Math.abs(f.col-t.col); }
    Piece copy() { Bishop p = new Bishop(getColor()); p.setMoved(hasMoved()); return p; }
}
final class Knight extends Piece {
    Knight(Color c) { super(c, PieceType.KNIGHT); }
    boolean canMoveShape(Position f, Position t) {
        int dr=Math.abs(f.row-t.row), dc=Math.abs(f.col-t.col); return dr*dc==2;
    }
    Piece copy() { Knight p = new Knight(getColor()); p.setMoved(hasMoved()); return p; }
}
final class Pawn extends Piece {
    Pawn(Color c) { super(c, PieceType.PAWN); }
    boolean canMoveShape(Position f, Position t) {
        int direction = getColor()==Color.WHITE ? -1 : 1;
        int dr=t.row-f.row, dc=Math.abs(t.col-f.col);
        return dr==direction && dc<=1 || dr==2*direction && dc==0 && !hasMoved();
    }
    Piece copy() { Pawn p = new Pawn(getColor()); p.setMoved(hasMoved()); return p; }
}

// Board is responsible only for storage/setup/display, not game rules.
final class Board {
    private final Piece[][] squares = new Piece[8][8];
    Board() { setup(); }
    Piece get(Position p) { return p.isOnBoard() ? squares[p.row][p.col] : null; }
    void put(Position p, Piece piece) { squares[p.row][p.col] = piece; }
    Piece remove(Position p) { Piece old=get(p); put(p,null); return old; }
    private void setup() {
        PieceType[] back = {PieceType.ROOK,PieceType.KNIGHT,PieceType.BISHOP,PieceType.QUEEN,
                PieceType.KING,PieceType.BISHOP,PieceType.KNIGHT,PieceType.ROOK};
        for (int c=0;c<8;c++) {
            put(new Position(0,c), create(back[c],Color.BLACK));
            put(new Position(1,c), new Pawn(Color.BLACK));
            put(new Position(6,c), new Pawn(Color.WHITE));
            put(new Position(7,c), create(back[c],Color.WHITE));
        }
    }
    static Piece create(PieceType type, Color color) {
        switch(type) {
            case KING: return new King(color); case QUEEN: return new Queen(color);
            case ROOK: return new Rook(color); case BISHOP: return new Bishop(color);
            case KNIGHT: return new Knight(color); default: return new Pawn(color);
        }
    }
    Position findKing(Color color) {
        for(int r=0;r<8;r++) for(int c=0;c<8;c++) {
            Piece p=squares[r][c]; if(p instanceof King && p.getColor()==color) return new Position(r,c);
        }
        throw new IllegalStateException("King missing for " + color);
    }
    void print() {
        System.out.println("  a b c d e f g h");
        for(int r=0;r<8;r++) {
            System.out.print((8-r)+" ");
            for(int c=0;c<8;c++) {
                Piece p=squares[r][c];
                String s=p==null?".":p.symbol(); System.out.print(s+" ");
            }
            System.out.println(8-r);
        }
        System.out.println("  a b c d e f g h");
    }
}

final class Game {
    private final Board board = new Board();
    private final Player white, black;
    private Color turn = Color.WHITE;
    private GameStatus status = GameStatus.ACTIVE;
    private Position enPassantTarget; // valid for one reply only

    Game(Player white, Player black) {
        if (white.getColor()!=Color.WHITE || black.getColor()!=Color.BLACK)
            throw new IllegalArgumentException("First player must be White, second must be Black");
        this.white=white; this.black=black;
    }
    Color getTurn() { return turn; }
    GameStatus getStatus() { return status; }
    Board getBoard() { return board; }

    // Public use-case: validate and execute one move. No caller edits Board directly.
    void makeMove(Move move) {
        if (status==GameStatus.WHITE_WON || status==GameStatus.BLACK_WON || status==GameStatus.STALEMATE)
            throw new IllegalStateException("Game has already finished: " + status);
        Piece piece=board.get(move.from);
        if (piece==null || piece.getColor()!=turn) throw new IllegalArgumentException("Select your own piece");
        Piece target=board.get(move.to);
        if (target!=null && target.getColor()==turn) throw new IllegalArgumentException("Destination has your own piece");
        if (!isLegalMove(move, turn)) throw new IllegalArgumentException("Illegal move: " + move.from + " -> " + move.to);

        execute(move);
        turn=turn.opposite();
        updateStatus();
    }

    // A legal move is a valid piece move that does not expose the mover's King.
    private boolean isLegalMove(Move move, Color color) {
        Piece piece=board.get(move.from);
        if(piece==null || piece.getColor()!=color || !move.from.isOnBoard() || !move.to.isOnBoard() || move.from.equals(move.to)) return false;
        if(piece instanceof Pawn && (move.to.row==0 || move.to.row==7) && move.promotion!=null
                && (move.promotion==PieceType.KING || move.promotion==PieceType.PAWN)) return false;
        if(!(piece instanceof Pawn) && move.promotion!=null) return false;
        Piece target=board.get(move.to);
        // The King is never captured; a legal move must resolve check instead.
        if(target instanceof King || (target!=null && target.getColor()==color)) return false;
        if(piece instanceof King && Math.abs(move.to.col-move.from.col)==2) {
            if(!canCastle(move.from,move.to,color)) return false;
        } else if(!isPseudoLegal(move,piece)) return false;

        // Simulate, test King safety, then restore. This keeps the real board unchanged.
        Snapshot snapshot=new Snapshot(board, enPassantTarget);
        execute(move);
        boolean safe=!isInCheck(color);
        snapshot.restore(board);
        enPassantTarget=snapshot.enPassant;
        return safe;
    }

    private boolean isPseudoLegal(Move m, Piece p) {
        int dr=m.to.row-m.from.row, dc=m.to.col-m.from.col;
        Piece target=board.get(m.to);
        if(p instanceof Pawn) {
            int dir=p.getColor()==Color.WHITE?-1:1;
            if(dc==0) {
                if(target!=null) return false;
                if(dr==dir) return true;
                return dr==2*dir && !p.hasMoved() && board.get(new Position(m.from.row+dir,m.from.col))==null;
            }
            if(Math.abs(dc)==1 && dr==dir) {
                if(target!=null && target.getColor()!=p.getColor()) return true;
                return target==null && enPassantTarget!=null && enPassantTarget.equals(m.to);
            }
            return false;
        }
        if(!p.canMoveShape(m.from,m.to)) return false;
        if(p instanceof Knight || p instanceof King) return true;
        int sr=Integer.compare(m.to.row,m.from.row), sc=Integer.compare(m.to.col,m.from.col);
        int r=m.from.row+sr,c=m.from.col+sc;
        while(r!=m.to.row || c!=m.to.col) {
            if(board.get(new Position(r,c))!=null) return false;
            r+=sr;c+=sc;
        }
        return true;
    }

    private boolean canCastle(Position from, Position to, Color color) {
        Piece king=board.get(from);
        if(!(king instanceof King) || king.hasMoved() || from.col!=4 || from.row!=(color==Color.WHITE?7:0)) return false;
        if(isInCheck(color)) return false;
        boolean kingSide=to.col==6, queenSide=to.col==2;
        if(!kingSide && !queenSide) return false;
        int rookCol=kingSide?7:0;
        Piece rook=board.get(new Position(from.row,rookCol));
        if(!(rook instanceof Rook) || rook.getColor()!=color || rook.hasMoved()) return false;
        int start=kingSide?5:1, end=kingSide?6:3;
        for(int c=start;c<=end;c++) if(board.get(new Position(from.row,c))!=null) return false;
        // King may not cross or land on an attacked square.
        int through=kingSide?5:3;
        return !isSquareAttacked(new Position(from.row,through),color.opposite())
                && !isSquareAttacked(to,color.opposite());
    }

    // Applies a move after validation. Also used temporarily by the simulation above.
    private void execute(Move m) {
        Piece piece=board.remove(m.from);
        Piece captured=board.get(m.to);
        int dr=m.to.row-m.from.row, dc=m.to.col-m.from.col;
        if(piece instanceof Pawn && Math.abs(dc)==1 && captured==null && enPassantTarget!=null && enPassantTarget.equals(m.to)) {
            board.remove(new Position(m.from.row,m.to.col)); // remove the pawn passed over
        }
        if(piece instanceof King && Math.abs(dc)==2) {
            boolean kingSide=dc>0; int rookFrom=kingSide?7:0, rookTo=kingSide?5:3;
            Piece rook=board.remove(new Position(m.from.row,rookFrom));
            rook.markMoved(); board.put(new Position(m.from.row,rookTo),rook);
        }
        // A pawn reaching the last rank must promote; default to Queen if caller omitted choice.
        if(piece instanceof Pawn && (m.to.row==0 || m.to.row==7)) {
            PieceType choice=m.promotion==null?PieceType.QUEEN:m.promotion;
            if(choice==PieceType.KING || choice==PieceType.PAWN) throw new IllegalArgumentException("Promotion must be Q, R, B or N");
            piece=Board.create(choice,piece.getColor());
        }
        piece.markMoved(); board.put(m.to,piece);
        enPassantTarget=null;
        if(piece instanceof Pawn && Math.abs(dr)==2) enPassantTarget=new Position(m.from.row+dr/2,m.from.col);
    }

    boolean isInCheck(Color color) { return isSquareAttacked(board.findKing(color),color.opposite()); }
    private boolean isSquareAttacked(Position square, Color byColor) {
        for(int r=0;r<8;r++) for(int c=0;c<8;c++) {
            Piece p=board.get(new Position(r,c)); if(p==null || p.getColor()!=byColor) continue;
            int dr=square.row-r, dc=square.col-c;
            if(p instanceof Pawn) {
                int dir=byColor==Color.WHITE?-1:1;
                if(dr==dir && Math.abs(dc)==1) return true;
            } else if(p.canMoveShape(new Position(r,c),square)) {
                if(p instanceof Knight || p instanceof King) return true;
                int sr=Integer.compare(square.row,r), sc=Integer.compare(square.col,c);
                int rr=r+sr,cc=c+sc; boolean clear=true;
                while(rr!=square.row || cc!=square.col) {
                    if(board.get(new Position(rr,cc))!=null) { clear=false; break; }
                    rr+=sr;cc+=sc;
                }
                if(clear) return true;
            }
        }
        return false;
    }

    private List<Move> legalMoves(Color color) {
        List<Move> result=new ArrayList<>();
        for(int r=0;r<8;r++) for(int c=0;c<8;c++) {
            Position from=new Position(r,c); Piece p=board.get(from);
            if(p==null || p.getColor()!=color) continue;
            for(int tr=0;tr<8;tr++) for(int tc=0;tc<8;tc++) {
                Position to=new Position(tr,tc); Move m=new Move(from,to);
                if(isLegalMove(m,color)) result.add(m);
            }
        }
        return result;
    }

    private void updateStatus() {
        boolean check=isInCheck(turn);
        if(!legalMoves(turn).isEmpty()) status=check?GameStatus.CHECK:GameStatus.ACTIVE;
        else if(check) status=turn==Color.WHITE?GameStatus.BLACK_WON:GameStatus.WHITE_WON;
        else status=GameStatus.STALEMATE;
    }

    // A compact snapshot lets legality checks simulate special moves and restore all state.
    private static final class Snapshot {
        final Piece[][] pieces=new Piece[8][8];
        final Map<Piece,Boolean> moved=new IdentityHashMap<>();
        final Position enPassant;
        Snapshot(Board b, Position ep) {
            enPassant=ep;
            for(int r=0;r<8;r++) for(int c=0;c<8;c++) {
                Piece p=b.get(new Position(r,c));
                if(p!=null) { pieces[r][c]=p; moved.put(p,p.hasMoved()); }
            }
        }
        void restore(Board b) {
            for(int r=0;r<8;r++) for(int c=0;c<8;c++) b.put(new Position(r,c),pieces[r][c]);
            for(Map.Entry<Piece,Boolean> e:moved.entrySet()) e.getKey().setMoved(e.getValue());
        }
    }
}

public class Main {
    public static void main(String[] args) {
        Player white=new Player("Alice",Color.WHITE);
        Player black=new Player("Bob",Color.BLACK);
        Game game=new Game(white,black);
        System.out.println("Starting position:");
        game.getBoard().print();

        // Scholar's Mate demo: e4 e5 Bc4 Nc6 Qh5 Nf6 Qxf7#.
        // Coordinates use algebraic notation (e2 = file e, rank 2).
        play(game,"e2","e4"); play(game,"e7","e5");
        play(game,"f1","c4"); play(game,"b8","c6");
        play(game,"d1","h5"); play(game,"g8","f6");
        play(game,"h5","f7");
        System.out.println("Final status: " + game.getStatus());
        game.getBoard().print();
    }
    private static void play(Game game,String from,String to) {
        game.makeMove(new Move(parse(from),parse(to)));
        System.out.println(game.getTurn()+" to move; status="+game.getStatus());
    }
    private static Position parse(String square) {
        if(square==null || !square.matches("[a-h][1-8]")) throw new IllegalArgumentException("Bad square: "+square);
        return new Position(8-Character.getNumericValue(square.charAt(1)),square.charAt(0)-'a');
    }
}
