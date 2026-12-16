package com.tomtoeic.support;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class SupportModels {
    private SupportModels() {}
    public record Input(@NotNull @Size(max=2000) String body,@Size(max=1398130) String image,
        @Pattern(regexp="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}") String requestId) {}
    public record Message(String id,String sender,String body,String image,OffsetDateTime createdAt) {}
    public record Page(List<Message> items,boolean hasMore,String nextBefore) {}
    public record Previous(String id,String requestHash) {}
    public record Conversation(String userId,String displayName,String email,String lastMessageId,String preview,
        String sender,OffsetDateTime updatedAt,long unreadCount) {}
    public record Inbox(List<Conversation> items,int page,boolean hasMore) {}
    public record Summary(long unreadCount,long conversations,boolean emailConfigured,String emailRecipient,long pendingEmails) {}
    public record ReadInput(@NotBlank @Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String throughId) {}
}
