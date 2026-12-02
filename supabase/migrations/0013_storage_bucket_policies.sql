-- avatars: anyone can read (public bucket), owner can write/update/delete their own folder
create policy "avatars_public_read" on storage.objects
  for select using (bucket_id = 'avatars');

create policy "avatars_owner_write" on storage.objects
  for insert with check (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

create policy "avatars_owner_update" on storage.objects
  for update using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

create policy "avatars_owner_delete" on storage.objects
  for delete using (bucket_id = 'avatars' and (storage.foldername(name))[1] = auth.uid()::text);

-- chat-media: private, owner-only read/write (media sending is not implemented client-side yet;
-- migration 0012 blocks non-text messages from clients — this just readies the bucket)
create policy "chat_media_owner_read" on storage.objects
  for select using (bucket_id = 'chat-media' and (storage.foldername(name))[1] = auth.uid()::text);

create policy "chat_media_owner_write" on storage.objects
  for insert with check (bucket_id = 'chat-media' and (storage.foldername(name))[1] = auth.uid()::text);

-- report-evidence: intentionally no client policies — service role only (submit-report function).
