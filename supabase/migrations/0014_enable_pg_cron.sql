create extension if not exists pg_cron;

select cron.schedule('purge-expired-ephemeral', '*/15 * * * *',
                      'select public.purge_expired_ephemeral()');
