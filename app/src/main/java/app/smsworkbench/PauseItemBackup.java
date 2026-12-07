package app.smsworkbench;
import java.io.*;
import java.util.*;
final class PauseItemBackup {
    record Item(String id, String name, long amount, long created, long remind, String status) {}
    static String encode(Item item) throws IOException {
        var buffer=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(buffer)){out.writeUTF(item.id());out.writeUTF(item.name());out.writeLong(item.amount());out.writeLong(item.created());out.writeLong(item.remind());out.writeUTF(item.status());}
        return Base64.getEncoder().encodeToString(buffer.toByteArray());
    }
    static Item decode(String raw) throws IOException {
        try(var in=new DataInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(raw)))) {
            var item=new Item(in.readUTF(),in.readUTF(),in.readLong(),in.readLong(),in.readLong(),in.readUTF());
            if(in.available()!=0||item.amount()<0||item.id().isEmpty()||!Set.of("WAITING","BOUGHT","SKIPPED","CANCELLED").contains(item.status()))throw new IOException("Invalid pause item");
            return item;
        }catch(IllegalArgumentException invalid){throw new IOException("Invalid pause item",invalid);}
    }
}
