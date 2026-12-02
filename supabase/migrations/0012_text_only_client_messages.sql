-- ChatFriends 0012: clients may only send plain-text messages.
--
-- messages.message_type allows 'image', 'audio' and 'system', and the insert grant let any member
-- set it with arbitrary content. That meant:
--   * a client could forge a 'system' message ("Profiles revealed...") in a stranger chat, and
--   * an 'image'/'audio' message's content is a storage path that the app turns into a signed URL,
--     so a client could point it at any other chat's media.
-- Media sending is not implemented in the app (and there are no chat-media storage policies), so
-- until it is, and moderated, the database refuses it. Backend code (postgres / service_role / a
-- SECURITY DEFINER function) is unaffected: only the client roles are checked.
create or replace function public.trg_messages_text_only_from_clients()
returns trigger
language plpgsql
as $$
begin
  if new.message_type <> 'text' and current_user in ('authenticated', 'anon') then
    raise exception 'media_not_supported' using errcode = '42501';
  end if;
  return new;
end $$;

create trigger messages_text_only_from_clients
  before insert on public.messages
  for each row execute function public.trg_messages_text_only_from_clients();
