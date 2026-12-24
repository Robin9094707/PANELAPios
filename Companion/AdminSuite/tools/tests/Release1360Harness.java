package eu.simplexsmp.adminsuite;
import java.nio.file.*;
import java.util.*;

final class Release1360Harness {
    public static void main(String[] args) throws Exception {
        Path dir=Files.createTempDirectory("suite-upgrade-");
        Path file=dir.resolve("users.properties");
        Files.writeString(file,"u.staff.hash=existing\nu.staff.permissions=data.players,legacy.custom\nu.staff.manager=chief\nu.staff.delegated-grants=data.players\nu.staff.extra=preserve\n");
        var before=new AppUsers(file);
        assert before.enabled("staff");
        assert before.permissions("staff").equals(Set.of("legacy.custom","data.players"));
        before.save("staff","",before.permissions("staff"),true);
        var after=new AppUsers(file);
        assert after.permissions("staff").equals(before.permissions("staff"));
        assert after.adminPolicy("staff").manager().equals("chief");
        assert after.adminPolicy("staff").grants().equals(Set.of("data.players"));
        Properties stored=new Properties();
        try(var in=Files.newInputStream(file)){stored.load(in);}
        assert "existing".equals(stored.getProperty("u.staff.hash"));
        assert "preserve".equals(stored.getProperty("u.staff.extra"));
        assert !after.canRecruit("staff");
        Files.writeString(file,"\nu.chief.hash=existing\nu.chief.permissions=*\nu.chief.owner=true\n",StandardOpenOption.APPEND);
        var users=new AppUsers(file);
        Set<String> available=Set.of("data.players","data.chat","*","action.accounts.update");
        users.promote("chief","staff",true);
        assert users.canRecruit("staff");
        assert !users.mayPromote("staff","chief");
        assert !users.mayPromote("staff","staff");
        for(String invalid:List.of("data.chat","*","action.accounts.update")){
            try{users.invite("staff","no",Set.of(invalid),true,available);throw new AssertionError(invalid);}
            catch(IllegalArgumentException expected){assert !users.exists("no");}
        }
        String password=users.invite("staff","first",Set.of("data.players"),true,available);
        assert users.mustChange("first") && "first".equals(users.verifyPassword("first",password));
        assert !Files.readString(file).contains(password);
        users.replacePassword("first","fixture-long-password",null);
        users.invite("first","second",Set.of("data.players"),false,available);
        assert !users.canRecruit("second") && !users.mayPromote("staff","second");
        users.promote("first","second",true);
        assert users.canRecruit("second");
        users.promote("chief","second",false);
        assert !users.mayPromote("first","second");
        users.promote("chief","staff",false);
        assert !users.canRecruit("first");
        assert users.permissions("second").contains("data.players");
        users.quickEdit("chief","staff",Set.of(),available);
        assert users.permissions("staff").contains("legacy.custom");
        assert new AppUsers(file).permissions("second").isEmpty();
        users.quickEdit("chief","staff",Set.of("data.players"),available);
        assert users.permissions("second").equals(Set.of("data.players"));
        users.setPausedUntil("staff",System.currentTimeMillis()+60000,true);
        assert users.ownerPaused("staff") && users.permissions("second").isEmpty();
        users.setPausedUntil("staff",0);
        assert !users.canPassword("staff","first",false);
        assert !users.canPassword("staff","chief",false);
        assert !users.canPassword("chief","chief",false);
        assert users.canPassword("chief","first",false);
        try{users.grantPassword("staff","first","staff",false,true);throw new AssertionError();}
        catch(AppApiManager.ApiError denial){assert denial.code==403;}
        users.grantPassword("chief","first","staff",false,true);
        assert users.canPassword("staff","first",false);
        assert !users.canPassword("staff","first",true);
        assert !users.canPassword("staff","second",false);
        var now=System.currentTimeMillis();
        var session=users.createSession("first",now,600000,Map.of());
        var setup=users.setupCode("first",10,now);
        assert users.authenticate(session)!=null;
        users.enableTotp("first","fixture-mfa");
        var replacement=AppUsers.preparedPassword("first","fixture-managed-password");
        users.managedPassword("staff","first",replacement);
        var loaded=new AppUsers(file);
        assert loaded.authenticate(session)==null && loaded.setupExpiry("first")==0;
        assert loaded.verifyPassword("first","fixture-long-password")==null;
        assert loaded.verifyPassword("first","fixture-managed-password").equals("first");
        assert loaded.mfa("first") && loaded.mustChange("first");
        assert !Files.readString(file).contains("fixture-managed-password");
        assert loaded.permissions("first").equals(Set.of("data.players"));
        users.grantPassword("chief","first","staff",false,false);
        try{users.managedPassword("staff","first",replacement);throw new AssertionError();}
        catch(AppApiManager.ApiError denial){assert denial.code==403;}
        users.setMinecraft("first",UUID.randomUUID());
        users.grantPassword("chief","first","staff",true,true);
        assert users.canPassword("staff","first",true);
        users.setMinecraft("first",null);
        assert !users.canPassword("staff","first",true);
        System.out.println("10.38.0: scoped password management, MFA, revocation and migration passed");
        users.rename("staff","lead");
        assert users.adminPolicy("first").manager().equals("lead");
        users.delete("lead");
        assert !users.enabled("first") && users.permissions("second").isEmpty();
        System.out.println("10.37.0: Team hierarchy and migration passed");
        Files.delete(file);
        Files.delete(dir);
        System.out.println("10.36.0: existing user, permissions, delegation and unknown settings preserved");
    }
}
