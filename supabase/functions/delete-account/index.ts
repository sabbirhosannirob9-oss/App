Deno.serve(async (req: Request) => {
  if (req.method !== "POST") return new Response("Method not allowed", { status: 405 });
  const auth = req.headers.get("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return Response.json({ error: "Unauthorized" }, { status: 401 });
  const base = Deno.env.get("SUPABASE_URL")!;
  const anon = Deno.env.get("SUPABASE_ANON_KEY")!;
  const service = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY")!;
  const userResponse = await fetch(base + "/auth/v1/user", { headers: { apikey: anon, Authorization: auth } });
  if (!userResponse.ok) return Response.json({ error: "Invalid session" }, { status: 401 });
  const user = await userResponse.json();
  const deleted = await fetch(base + "/auth/v1/admin/users/" + user.id, {
    method: "DELETE", headers: { apikey: service, Authorization: "Bearer " + service },
  });
  if (!deleted.ok) return Response.json({ error: "Could not delete account" }, { status: 502 });
  return Response.json({ success: true });
});
