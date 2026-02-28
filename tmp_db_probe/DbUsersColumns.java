import java.sql.*;
import java.util.*;

public class DbUsersColumns {
  public static void main(String[] args) throws Exception {
    String url=args[0], user=args[1], pwd=args[2];
    try(Connection c=DriverManager.getConnection(url,user,pwd)){
      String[] dbs={"chengji_platform","edu_app","teach"};
      for(String db:dbs){
        System.out.println("DB="+db);
        String sql="SELECT column_name,column_type,is_nullable,column_default FROM information_schema.columns WHERE table_schema=? AND table_name='users' ORDER BY ordinal_position";
        try(PreparedStatement ps=c.prepareStatement(sql)){
          ps.setString(1,db);
          try(ResultSet rs=ps.executeQuery()){
            while(rs.next()){
              System.out.println("  "+rs.getString(1)+"|"+rs.getString(2)+"|nullable="+rs.getString(3)+"|default="+rs.getString(4));
            }
          }
        }
      }
    }
  }
}
