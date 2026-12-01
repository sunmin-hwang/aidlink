package io.aidlink.user.application;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

/** Independent of DB backups: preserve this file when restoring a database. No email or profile is stored. */
@Component
@Profile("postgres")
public class AccountErasureLedger {
    public record Entry(long userId,String createdAt,String erasedAt) { }
    private final Path path;
    private final ObjectMapper mapper;
    public AccountErasureLedger(@Value("${aidlink.account.erasure-ledger-path:./build/private/account-erasure.jsonl}") String path,
                                ObjectMapper mapper) {
        this.path=Path.of(path).toAbsolutePath().normalize(); this.mapper=mapper;
        try {
            Files.createDirectories(this.path.getParent());
            if(!Files.exists(this.path)) Files.createFile(this.path);
        } catch(java.io.IOException exception) {throw unavailable();}
    }
    public synchronized List<Entry> entries() {
        try {
            var result=new ArrayList<Entry>();
            for(String line:Files.readAllLines(path,StandardCharsets.UTF_8)) {
                if(line.isBlank()) continue;
                var entry=mapper.readValue(line,Entry.class);
                if(entry.userId()<=0) throw unavailable();
                Instant.parse(entry.createdAt());Instant.parse(entry.erasedAt());result.add(entry);
            }
            return result;
        } catch(Exception exception) {throw unavailable();}
    }
    public synchronized void record(long userId,Instant createdAt,Instant erasedAt) {
        try(var channel=FileChannel.open(path,StandardOpenOption.WRITE,StandardOpenOption.APPEND);
            var lock=channel.lock()) {
            byte[] bytes=(mapper.writeValueAsString(new Entry(userId,createdAt.toString(),erasedAt.toString()))+"\n").getBytes(StandardCharsets.UTF_8);
            var buffer=ByteBuffer.wrap(bytes);while(buffer.hasRemaining()) channel.write(buffer);
            channel.force(true); // Record before erasing DB data; a failed DB commit can be safely replayed.
        } catch(Exception exception) {throw unavailable();}
    }
    public boolean available() {return Files.isReadable(path)&&Files.isWritable(path);}
    private static IllegalStateException unavailable() {return new IllegalStateException("Account erasure ledger is unavailable; restore access is blocked.");}
}
