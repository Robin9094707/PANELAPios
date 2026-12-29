package eu.simplexsmp.adminsuite;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/** Single durable transaction boundary for balances, stock, limits and receipts. No Bukkit calls. */
final class EconomyStore implements AutoCloseable {
    static final long MAX=Long.MAX_VALUE/4;
    record Offer(String id,String de,String en,byte[] item,long price,long stock,long limit,long expires,String icon,long revision,boolean enabled,byte[] currency) {
        Offer(String id,String de,String en,byte[] item,long price,long stock,long limit,long expires,String icon,long revision,boolean enabled){this(id,de,en,item,price,stock,limit,expires,icon,revision,enabled,new byte[0]);}
        boolean itemPayment(){return currency!=null&&currency.length>0;}
    }
    record Receipt(String id,UUID owner,String offer,byte[] item,long price,String state,long created,byte[] currency) {
        Receipt(String id,UUID owner,String offer,byte[] item,long price,String state,long created){this(id,owner,offer,item,price,state,created,new byte[0]);}
        boolean itemPayment(){return currency!=null&&currency.length>0;}
    }
    record Note(String id,UUID owner,String actor,String titleDe,String titleEn,String de,String en,int priority,boolean menu,long created,long sent,long ack,String language,int delaySeconds) {
        Note(String id,UUID owner,String actor,String titleDe,String titleEn,String de,String en,int priority,boolean menu,long created,long sent,long ack,String language){this(id,owner,actor,titleDe,titleEn,de,en,priority,menu,created,sent,ack,language,-1);}
        Note(String id,UUID owner,String actor,String titleDe,String titleEn,String de,String en,int priority,boolean menu,long created,long sent,long ack){this(id,owner,actor,titleDe,titleEn,de,en,priority,menu,created,sent,ack,"auto");}
    }
    private final Connection db;
    EconomyStore(Path file) throws Exception {
        Files.createDirectories(file.getParent());
        Class.forName("org.sqlite.JDBC");db=DriverManager.getConnection("jdbc:sqlite:"+file.toAbsolutePath());
        try(Statement s=db.createStatement()) {
            s.execute("PRAGMA journal_mode=WAL");s.execute("PRAGMA synchronous=FULL");s.execute("PRAGMA busy_timeout=5000");
            s.execute("CREATE TABLE IF NOT EXISTS accounts(uuid TEXT PRIMARY KEY,balance INTEGER NOT NULL CHECK(balance>=0))");
            s.execute("CREATE TABLE IF NOT EXISTS offers(id TEXT PRIMARY KEY,de TEXT NOT NULL,en TEXT NOT NULL,item BLOB NOT NULL,price INTEGER NOT NULL CHECK(price>0),stock INTEGER NOT NULL CHECK(stock>=-1),lim INTEGER NOT NULL CHECK(lim>=0),expires INTEGER NOT NULL,icon TEXT NOT NULL,revision INTEGER NOT NULL,enabled INTEGER NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS receipts(id TEXT PRIMARY KEY,uuid TEXT NOT NULL,offer TEXT NOT NULL,item BLOB NOT NULL,price INTEGER NOT NULL,state TEXT NOT NULL,created INTEGER NOT NULL)");
            s.execute("CREATE INDEX IF NOT EXISTS receipt_owner ON receipts(uuid,state)");
            s.execute("CREATE TABLE IF NOT EXISTS ledger(id INTEGER PRIMARY KEY AUTOINCREMENT,uuid TEXT NOT NULL,delta INTEGER NOT NULL,reason TEXT NOT NULL,created INTEGER NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS notes(id TEXT PRIMARY KEY,uuid TEXT NOT NULL,actor TEXT NOT NULL,title_de TEXT NOT NULL,title_en TEXT NOT NULL,de TEXT NOT NULL,en TEXT NOT NULL,priority INTEGER NOT NULL,menu INTEGER NOT NULL,created INTEGER NOT NULL,sent INTEGER NOT NULL DEFAULT 0,ack INTEGER NOT NULL DEFAULT 0)");
            s.execute("CREATE INDEX IF NOT EXISTS note_owner ON notes(uuid,ack,priority)");
            addColumn("offers","currency","BLOB NOT NULL DEFAULT X''");
            addColumn("receipts","currency","BLOB NOT NULL DEFAULT X''");
            addColumn("notes","language","TEXT NOT NULL DEFAULT 'auto'");
            addColumn("notes","delay_seconds","INTEGER NOT NULL DEFAULT -1");
            // 11.0.0: presentation only; an older JAR ignores this table and keeps working.
            s.execute("CREATE TABLE IF NOT EXISTS offer_meta(offer TEXT PRIMARY KEY,category TEXT NOT NULL DEFAULT '',position INTEGER NOT NULL DEFAULT 0,featured INTEGER NOT NULL DEFAULT 0,de TEXT NOT NULL DEFAULT '',en TEXT NOT NULL DEFAULT '')");
            s.execute("PRAGMA user_version=3");
        }
    }
    private void addColumn(String table,String column,String definition)throws SQLException {
        try(Statement s=db.createStatement();ResultSet r=s.executeQuery("PRAGMA table_info("+table+")")){while(r.next())if(column.equals(r.getString("name")))return;}
        try(Statement s=db.createStatement()){s.execute("ALTER TABLE "+table+" ADD COLUMN "+column+" "+definition);}
    }
    private void exec(String sql,Object...values) throws SQLException {try(PreparedStatement s=db.prepareStatement(sql)){bind(s,values);s.executeUpdate();}}
    private static void bind(PreparedStatement s,Object...v)throws SQLException {for(int i=0;i<v.length;i++)s.setObject(i+1,v[i] instanceof UUID?v[i].toString():v[i]);}
    synchronized long migrate(UUID id,long legacy) throws SQLException {
        exec("INSERT OR IGNORE INTO accounts(uuid,balance) VALUES(?,?)",id,Math.min(MAX,Math.max(0,legacy)));return balance(id);
    }
    synchronized long balance(UUID id) throws SQLException {try(PreparedStatement s=db.prepareStatement("SELECT balance FROM accounts WHERE uuid=?")){bind(s,id);try(ResultSet r=s.executeQuery()){return r.next()?r.getLong(1):0;}}}
    synchronized long change(UUID id,long amount,String reason,boolean absolute) throws SQLException {
        db.setAutoCommit(false);try {
            exec("INSERT OR IGNORE INTO accounts VALUES(?,0)",id);
            long before=balance(id);long after=absolute?amount:Math.addExact(before,amount);
            if(after<0||after>MAX)throw new IllegalArgumentException("Insufficient funds or balance limit");
            exec("UPDATE accounts SET balance=? WHERE uuid=?",after,id);
            exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)",id,after-before,reason,System.currentTimeMillis());db.commit();return after;
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    synchronized boolean transfer(UUID from,UUID to,long amount,String reason)throws SQLException {
        if(amount<=0||amount>MAX||from.equals(to))return false;
        db.setAutoCommit(false);try {
            long a=balance(from),b=balance(to);if(a<amount||b>MAX-amount){db.rollback();return false;}
            exec("INSERT OR IGNORE INTO accounts VALUES(?,0)",to);
            exec("UPDATE accounts SET balance=? WHERE uuid=?",a-amount,from);exec("UPDATE accounts SET balance=? WHERE uuid=?",b+amount,to);
            long now=System.currentTimeMillis();exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)",from,-amount,reason,now);exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)",to,amount,reason,now);
            db.commit();return true;
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    synchronized boolean swapBalances(UUID left, UUID right, long expectedLeft, long expectedRight, String reason) throws SQLException {
        if (left.equals(right)) throw new IllegalArgumentException("Zwei Punktekonten erforderlich.");
        db.setAutoCommit(false);
        try {
            if (balance(left) != expectedLeft || balance(right) != expectedRight) { db.rollback(); return false; }
            exec("INSERT OR IGNORE INTO accounts VALUES(?,0)", left);
            exec("INSERT OR IGNORE INTO accounts VALUES(?,0)", right);
            exec("UPDATE accounts SET balance=? WHERE uuid=?", expectedRight, left);
            exec("UPDATE accounts SET balance=? WHERE uuid=?", expectedLeft, right);
            if (expectedLeft != expectedRight) {
                long now = System.currentTimeMillis();
                exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)", left, expectedRight - expectedLeft, reason, now);
                exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)", right, expectedLeft - expectedRight, reason, now);
            }
            db.commit();
            return true;
        } catch (SQLException | RuntimeException error) { db.rollback(); throw error; }
        finally { db.setAutoCommit(true); }
    }
    private static Offer offer(ResultSet r)throws SQLException {return new Offer(r.getString("id"),r.getString("de"),r.getString("en"),r.getBytes("item"),r.getLong("price"),r.getLong("stock"),r.getLong("lim"),r.getLong("expires"),r.getString("icon"),r.getLong("revision"),r.getBoolean("enabled"),r.getBytes("currency"));}
    synchronized List<Offer> offers()throws SQLException {List<Offer> out=new ArrayList<>();try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT * FROM offers ORDER BY id")){while(r.next())out.add(offer(r));}return out;}
    synchronized Offer offer(String id)throws SQLException {try(PreparedStatement s=db.prepareStatement("SELECT * FROM offers WHERE id=?")){bind(s,id);try(ResultSet r=s.executeQuery()){return r.next()?offer(r):null;}}}
    synchronized void put(Offer o)throws SQLException {
        if(o.price<=0||o.price>MAX||o.stock< -1||o.limit<0||o.expires<0||o.item.length==0||o.itemPayment()&&o.price>2304)throw new IllegalArgumentException("Invalid offer");
        exec("INSERT INTO offers(id,de,en,item,price,stock,lim,expires,icon,revision,enabled,currency) VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(id) DO UPDATE SET de=excluded.de,en=excluded.en,item=excluded.item,price=excluded.price,stock=excluded.stock,lim=excluded.lim,expires=excluded.expires,icon=excluded.icon,revision=offers.revision+1,enabled=excluded.enabled,currency=excluded.currency",o.id,o.de,o.en,o.item,o.price,o.stock,o.limit,o.expires,o.icon,o.revision,o.enabled?1:0,o.currency==null?new byte[0]:o.currency);
    }
    record Meta(String category,long position,boolean featured,String de,String en) { static final Meta NONE=new Meta("",0,false,"",""); }
    synchronized Map<String,Meta> metas()throws SQLException {Map<String,Meta> out=new HashMap<>();try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT * FROM offer_meta")){while(r.next())out.put(r.getString("offer"),new Meta(r.getString("category"),r.getLong("position"),r.getBoolean("featured"),r.getString("de"),r.getString("en")));}return out;}
    synchronized void meta(String id,Meta m)throws SQLException {exec("INSERT INTO offer_meta(offer,category,position,featured,de,en) VALUES(?,?,?,?,?,?) ON CONFLICT(offer) DO UPDATE SET category=excluded.category,position=excluded.position,featured=excluded.featured,de=excluded.de,en=excluded.en",id,m.category,m.position,m.featured?1:0,m.de,m.en);}
    /** Final removal is only possible while no purchase refers to the offer; otherwise it stays switched off. */
    synchronized boolean erase(String id)throws SQLException {
        try(PreparedStatement s=db.prepareStatement("SELECT COUNT(*) FROM receipts WHERE offer=?")){bind(s,id);try(ResultSet r=s.executeQuery()){r.next();if(r.getLong(1)>0){remove(id);return false;}}}
        exec("DELETE FROM offers WHERE id=?",id);exec("DELETE FROM offer_meta WHERE offer=?",id);return true;
    }
    synchronized List<Receipt> recent(int limit)throws SQLException {List<Receipt> out=new ArrayList<>();try(PreparedStatement s=db.prepareStatement("SELECT * FROM receipts ORDER BY created DESC LIMIT ?")){bind(s,limit);try(ResultSet r=s.executeQuery()){while(r.next())out.add(receipt(r));}}return out;}
    synchronized Map<String,long[]> sales()throws SQLException {Map<String,long[]> out=new HashMap<>();try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT offer,COUNT(*) n,SUM(CASE WHEN length(currency)=0 THEN price ELSE 0 END) sp FROM receipts WHERE state='DELIVERED' GROUP BY offer")){while(r.next())out.put(r.getString("offer"),new long[]{r.getLong("n"),r.getLong("sp")});}return out;}
    synchronized void remove(String id)throws SQLException {exec("UPDATE offers SET enabled=0,revision=revision+1 WHERE id=?",id);}
    synchronized boolean updateOfferDetails(Offer current, String de, String en, long price, long stock, boolean enabled) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(
                "UPDATE offers SET de=?,en=?,price=?,stock=?,enabled=?,revision=revision+1 WHERE id=? AND revision=? AND stock=?")) {
            bind(statement, de, en, price, stock, enabled ? 1 : 0, current.id, current.revision, current.stock);
            return statement.executeUpdate() == 1;
        }
    }
    synchronized long bought(UUID who,String id)throws SQLException {try(PreparedStatement s=db.prepareStatement("SELECT COUNT(*) FROM receipts WHERE uuid=? AND offer=? AND state NOT IN ('REFUNDED','REFUND_PENDING','REFUNDING')")){bind(s,who,id);try(ResultSet r=s.executeQuery()){r.next();return r.getLong(1);}}}
    synchronized Receipt purchase(UUID who,String id,long expectedRevision,String request)throws SQLException {
        return purchase(who,id,expectedRevision,request,false);
    }
    synchronized Receipt purchaseItem(UUID who,String id,long expectedRevision,String request)throws SQLException {return purchase(who,id,expectedRevision,request,true);}
    private Receipt purchase(UUID who,String id,long expectedRevision,String request,boolean itemPayment)throws SQLException {
        db.setAutoCommit(false);try {
            Receipt old=receipt(request);if(old!=null){if(!old.owner.equals(who)||!old.offer.equals(id)||old.itemPayment()!=itemPayment)throw new IllegalArgumentException("Invalid purchase token");db.rollback();return old;}
            Offer o=offer(id);long now=System.currentTimeMillis();
            if(o==null||o.itemPayment()!=itemPayment||!o.enabled||o.revision!=expectedRevision||o.stock==0||o.expires>0&&now>=o.expires)throw new IllegalArgumentException("Offer changed, expired or sold out");
            if(o.limit>0&&bought(who,id)>=o.limit)throw new IllegalArgumentException("Purchase limit reached");
            long before=balance(who);if(!itemPayment&&before<o.price)throw new IllegalArgumentException("Not enough Simplex Points");
            if(!itemPayment)exec("UPDATE accounts SET balance=? WHERE uuid=?",before-o.price,who);
            if(o.stock>0)exec("UPDATE offers SET stock=stock-1 WHERE id=?",id);
            String state=itemPayment?"DELIVERING":"PENDING";
            exec("INSERT INTO receipts(id,uuid,offer,item,price,state,created,currency) VALUES(?,?,?,?,?,?,?,?)",request,who,id,o.item,o.price,state,now,o.currency);
            if(!itemPayment)exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)",who,-o.price,"shop:"+request,now);
            db.commit();return new Receipt(request,who,id,o.item,o.price,state,now,o.currency);
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    private static Receipt receipt(ResultSet r)throws SQLException {return new Receipt(r.getString("id"),UUID.fromString(r.getString("uuid")),r.getString("offer"),r.getBytes("item"),r.getLong("price"),r.getString("state"),r.getLong("created"),r.getBytes("currency"));}
    synchronized Receipt receipt(String id)throws SQLException {try(PreparedStatement s=db.prepareStatement("SELECT * FROM receipts WHERE id=?")){bind(s,id);try(ResultSet r=s.executeQuery()){return r.next()?receipt(r):null;}}}
    synchronized List<Receipt> pending(UUID id)throws SQLException {List<Receipt> out=new ArrayList<>();try(PreparedStatement s=db.prepareStatement("SELECT * FROM receipts WHERE uuid=? AND state IN ('PENDING','REFUND_PENDING') ORDER BY created")){bind(s,id);try(ResultSet r=s.executeQuery()){while(r.next())out.add(receipt(r));}}return out;}
    synchronized List<Receipt> held()throws SQLException {List<Receipt> out=new ArrayList<>();try(Statement s=db.createStatement();ResultSet r=s.executeQuery("SELECT * FROM receipts WHERE state IN ('DELIVERING','REFUNDING') ORDER BY created")){while(r.next())out.add(receipt(r));}return out;}
    synchronized boolean transition(String id,String from,String to)throws SQLException {try(PreparedStatement s=db.prepareStatement("UPDATE receipts SET state=? WHERE id=? AND state=?")){bind(s,to,id,from);return s.executeUpdate()==1;}}
    synchronized boolean refund(String id)throws SQLException {
        db.setAutoCommit(false);try {
            Receipt r=receipt(id);if(r==null||!Set.of("PENDING","DELIVERING").contains(r.state)){db.rollback();return false;}
            long before=balance(r.owner);if(!r.itemPayment()&&before>MAX-r.price)throw new IllegalArgumentException("Balance limit reached");
            if(!r.itemPayment())exec("UPDATE accounts SET balance=? WHERE uuid=?",before+r.price,r.owner);
            exec("UPDATE offers SET stock=stock+1 WHERE id=? AND stock>=0",r.offer);
            exec("UPDATE receipts SET state=? WHERE id=?",r.itemPayment()?"REFUND_PENDING":"REFUNDED",id);
            if(!r.itemPayment())exec("INSERT INTO ledger(uuid,delta,reason,created) VALUES(?,?,?,?)",r.owner,r.price,"refund:"+id,System.currentTimeMillis());db.commit();return true;
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    /** Cancel a confirmed unpaid item exchange without creating items or touching points. */
    synchronized boolean cancelUnpaid(String id)throws SQLException {
        db.setAutoCommit(false);try{Receipt r=receipt(id);if(r==null||!r.itemPayment()||!r.state.equals("DELIVERING")){db.rollback();return false;}
            exec("UPDATE receipts SET state='REFUNDED' WHERE id=?",id);exec("UPDATE offers SET stock=stock+1 WHERE id=? AND stock>=0",r.offer);db.commit();return true;
        }catch(SQLException|RuntimeException e){db.rollback();throw e;}finally{db.setAutoCommit(true);}
    }
    synchronized void note(Note n)throws SQLException {
        exec("INSERT INTO notes(id,uuid,actor,title_de,title_en,de,en,priority,menu,created,sent,ack,language,delay_seconds) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?)",n.id,n.owner,n.actor,n.titleDe,n.titleEn,n.de,n.en,n.priority,n.menu?1:0,n.created,n.sent,n.ack,n.language,n.delaySeconds);
    }
    private static Note note(ResultSet r)throws SQLException {return new Note(r.getString("id"),UUID.fromString(r.getString("uuid")),r.getString("actor"),r.getString("title_de"),r.getString("title_en"),r.getString("de"),r.getString("en"),r.getInt("priority"),r.getBoolean("menu"),r.getLong("created"),r.getLong("sent"),r.getLong("ack"),r.getString("language"),r.getInt("delay_seconds"));}
    synchronized List<Note> notes(UUID id,boolean unread)throws SQLException {List<Note> out=new ArrayList<>();try(PreparedStatement s=db.prepareStatement("SELECT * FROM notes WHERE uuid=?"+(unread?" AND ack=0":"")+" ORDER BY priority DESC,created")){bind(s,id);try(ResultSet r=s.executeQuery()){while(r.next())out.add(note(r));}}return out;}
    synchronized int pendingNoteCount(UUID player) throws SQLException {
        try (PreparedStatement query = db.prepareStatement("SELECT count(*) FROM notes WHERE uuid=? AND ack=0")) {
            bind(query, player);
            try (ResultSet result = query.executeQuery()) { return result.next() ? result.getInt(1) : 0; }
        }
    }

    synchronized List<Note> pendingNotes(int limit) throws SQLException {
        List<Note> result = new ArrayList<>();
        try (PreparedStatement query = db.prepareStatement("SELECT * FROM notes WHERE ack=0 ORDER BY priority DESC,created DESC LIMIT ?")) {
            bind(query, limit);
            try (ResultSet rows = query.executeQuery()) { while (rows.next()) result.add(note(rows)); }
        }
        return result;
    }

    synchronized List<Note> recentNotes(UUID owner, int limit) throws SQLException {
        List<Note> out = new ArrayList<>();
        try (PreparedStatement statement = db.prepareStatement("SELECT * FROM notes WHERE uuid=? ORDER BY created DESC,id LIMIT ?")) {
            bind(statement, owner, limit);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) out.add(note(rows));
            }
        }
        return out;
    }
    synchronized void sent(String id,UUID owner)throws SQLException {exec("UPDATE notes SET sent=CASE WHEN sent=0 THEN ? ELSE sent END WHERE id=? AND uuid=?",System.currentTimeMillis(),id,owner);}
    synchronized boolean ack(String id,UUID owner)throws SQLException {try(PreparedStatement s=db.prepareStatement("UPDATE notes SET ack=? WHERE id=? AND uuid=? AND sent>0 AND ack=0")){bind(s,System.currentTimeMillis(),id,owner);return s.executeUpdate()==1;}}
    synchronized boolean deleteNote(String id)throws SQLException {try(PreparedStatement s=db.prepareStatement("DELETE FROM notes WHERE id=? AND ack=0")){bind(s,id);return s.executeUpdate()==1;}}
    @Override public synchronized void close()throws SQLException {db.close();}
}
