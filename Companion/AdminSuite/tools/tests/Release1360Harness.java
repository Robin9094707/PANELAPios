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
        Files.delete(file);
        Files.delete(dir);
        System.out.println("10.36.0: existing user, permissions, delegation and unknown settings preserved");
    }
}
