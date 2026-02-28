import java.sql.*;
import java.util.*;

public class DbAudit {
  static final List<String> CORE = Arrays.asList(
    "users","problem_records","recite_records","wrong_book","knowledge_tags","recommendations","study_reports"
  );

  public static void main(String[] args) throws Exception {
    if (args.length < 3) {
      System.out.println("USAGE: DbAudit <url> <user> <pwd>");
      return;
    }
    String url=args[0], user=args[1], pwd=args[2];
    try(Connection c=DriverManager.getConnection(url,user,pwd)){
      System.out.println("CONNECTED_URL="+url);
      System.out.println("CONNECTED_USER="+user);
      System.out.println("CURRENT_DB="+scalar(c,"SELECT DATABASE()"));

      List<String> dbs=new ArrayList<>();
      try(Statement st=c.createStatement(); ResultSet rs=st.executeQuery("SHOW DATABASES")){
        while(rs.next()) dbs.add(rs.getString(1));
      }

      System.out.println("\n=== DATABASE_TABLE_COUNTS ===");
      for(String db:dbs){
        long t=count1(c,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE'",db);
        System.out.println(db+"|tables="+t);
      }

      List<String> candidates=new ArrayList<>();
      System.out.println("\n=== APP_SCHEMA_HITS ===");
      for(String db:dbs){
        int hits=0;
        for(String t:CORE){
          long n=count2(c,"SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_name=?",db,t);
          if(n>0) hits++;
        }
        if(hits>=3){
          candidates.add(db);
          System.out.println(db+"|core_hits="+hits+"/"+CORE.size());
        }
      }

      System.out.println("\n=== CORE_TABLE_ROWS_AND_RECENT ===");
      for(String db:candidates){
        System.out.println("DB="+db);
        long total=0;
        for(String t:CORE){
          if(!existsTable(c,db,t)) continue;
          long rows=countRows(c,db,t);
          total+=rows;
          String recent=recentTime(c,db,t);
          System.out.println("  "+t+"|rows="+rows+"|recent="+recent);
        }
        System.out.println("  total_core_rows="+total);
      }

      System.out.println("\n=== TABLE_SIGNATURES (column_name:type:nullability) ===");
      for(String db:candidates){
        System.out.println("DB="+db);
        for(String t:CORE){
          if(!existsTable(c,db,t)) continue;
          String sig=tableSignature(c,db,t);
          System.out.println("  "+t+"|sig="+sig);
        }
      }
    }
  }

  static String scalar(Connection c,String sql) throws SQLException{
    try(Statement st=c.createStatement(); ResultSet rs=st.executeQuery(sql)){
      if(rs.next()) return rs.getString(1);
      return "";
    }
  }

  static long count1(Connection c,String sql,String p1) throws SQLException{
    try(PreparedStatement ps=c.prepareStatement(sql)){
      ps.setString(1,p1);
      try(ResultSet rs=ps.executeQuery()){
        rs.next(); return rs.getLong(1);
      }
    }
  }

  static long count2(Connection c,String sql,String p1,String p2) throws SQLException{
    try(PreparedStatement ps=c.prepareStatement(sql)){
      ps.setString(1,p1); ps.setString(2,p2);
      try(ResultSet rs=ps.executeQuery()){
        rs.next(); return rs.getLong(1);
      }
    }
  }

  static boolean existsTable(Connection c,String db,String table) throws SQLException{
    try(PreparedStatement ps=c.prepareStatement("SELECT 1 FROM information_schema.tables WHERE table_schema=? AND table_name=? LIMIT 1")){
      ps.setString(1,db); ps.setString(2,table);
      try(ResultSet rs=ps.executeQuery()){ return rs.next(); }
    }
  }

  static long countRows(Connection c,String db,String table) throws SQLException{
    String sql="SELECT COUNT(*) FROM `"+db.replace("`","``")+"`.`"+table.replace("`","``")+"`";
    try(Statement st=c.createStatement(); ResultSet rs=st.executeQuery(sql)){
      rs.next(); return rs.getLong(1);
    }
  }

  static String recentTime(Connection c,String db,String table) throws SQLException{
    boolean hasCreated=hasColumn(c,db,table,"created_at");
    boolean hasUpdated=hasColumn(c,db,table,"updated_at");
    if(!hasCreated && !hasUpdated) return "-";

    String expr;
    if(hasCreated && hasUpdated) expr="GREATEST(MAX(created_at),MAX(updated_at))";
    else if(hasUpdated) expr="MAX(updated_at)";
    else expr="MAX(created_at)";

    String sql="SELECT "+expr+" FROM `"+db.replace("`","``")+"`.`"+table.replace("`","``")+"`";
    try(Statement st=c.createStatement(); ResultSet rs=st.executeQuery(sql)){
      rs.next();
      Timestamp ts=rs.getTimestamp(1);
      return ts==null?"null":ts.toString();
    }
  }

  static boolean hasColumn(Connection c,String db,String table,String col) throws SQLException{
    try(PreparedStatement ps=c.prepareStatement("SELECT 1 FROM information_schema.columns WHERE table_schema=? AND table_name=? AND column_name=? LIMIT 1")){
      ps.setString(1,db); ps.setString(2,table); ps.setString(3,col);
      try(ResultSet rs=ps.executeQuery()){ return rs.next(); }
    }
  }

  static String tableSignature(Connection c,String db,String table) throws SQLException{
    String sql="SELECT column_name, column_type, is_nullable FROM information_schema.columns WHERE table_schema=? AND table_name=? ORDER BY ordinal_position";
    List<String> parts=new ArrayList<>();
    try(PreparedStatement ps=c.prepareStatement(sql)){
      ps.setString(1,db); ps.setString(2,table);
      try(ResultSet rs=ps.executeQuery()){
        while(rs.next()){
          parts.add(rs.getString(1)+":"+rs.getString(2)+":"+rs.getString(3));
        }
      }
    }
    return String.join(",",parts);
  }
}
