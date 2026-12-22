import { Hono } from "hono";
import { spawn, type ChildProcess } from "child_process";
import fs from "fs";
import os from "os";
import path from "path";
import {
  listProfiles, sanitize, addMutProfile, addDeviceProfile,
  activateProfile, deleteProfile, getActiveProfile, getProfile,
} from "../profiles";
import { HIRO_BIN, HIRO_STATE } from "../providers/hiro";

const profiles = new Hono();

// Phone-friendly device sign-in page (same pattern as the MUT phone
// import): open on a phone on this Wi-Fi, enter the spare Apple ID,
// approve the 2FA prompt, and the device login job below completes.
// Same origin as the API, so its fetches need no CORS. Plain HTTP on
// the home LAN - home-network use only, like the rest of this API.
const LOGIN_PAGE = `<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Apple Music TV - Device sign-in</title>
<style>body{background:#111;color:#eee;font-family:-apple-system,sans-serif;margin:24px}
input{width:100%;padding:12px;margin:8px 0;background:#222;color:#fff;border:1px solid #444;border-radius:8px;font-size:16px}
button{width:100%;padding:14px;background:#fa233b;color:#fff;border:0;border-radius:8px;font-size:16px;font-weight:600}
#status{margin:16px 0;white-space:pre-wrap;color:#aaa;font-size:13px}</style></head>
<body><h2>Apple Music TV device sign-in</h2>
<p>Sign in with the Apple Account for Lossless / Hi-Res / Atmos playback. Approve the code on your trusted Apple device when prompted.</p>
<input id="email" type="email" placeholder="Apple ID email" autocomplete="username">
<input id="pw" type="password" placeholder="Password" autocomplete="current-password">
<button id="go">Sign in</button>
<div id="codebox" style="display:none">
<input id="code" inputmode="numeric" placeholder="6-digit code">
<button id="send">Submit code</button></div>
<div id="status"></div>
<script>
var jobId=null;
function st(t){document.getElementById('status').textContent=t;}
function poll(){
  fetch('/api/profiles/device/login/'+jobId).then(function(r){return r.json();}).then(function(j){
    if(j.error){st('Error: '+(j.error.message||JSON.stringify(j.error)));return;}
    st(j.outputTail||j.state);
    if(j.state==='waiting_code'){document.getElementById('codebox').style.display='block';setTimeout(poll,3000);}
    else if(j.state==='done'){st('Signed in. You can close this page and look at your TV.');}
    else if(j.state==='failed'){st('Sign-in failed. Stop and check the account in a browser before retrying.');}
    else setTimeout(poll,3000);
  }).catch(function(e){st('Poll failed: '+e);});
}
document.getElementById('go').onclick=function(){
  var email=document.getElementById('email').value;
  var pw=document.getElementById('pw').value;
  st('Signing in...');
  fetch('/api/profiles/device/login',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({email:email,password:pw})})
  .then(function(r){return r.json();}).then(function(j){
    if(j.error){st('Error: '+(j.error.message||JSON.stringify(j.error)));return;}
    jobId=j.jobId; poll();
  }).catch(function(e){st('Login failed: '+e);});
};
document.getElementById('send').onclick=function(){
  var code=document.getElementById('code').value.trim();
  fetch('/api/profiles/device/login/'+jobId+'/code',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({code:code})})
  .then(function(r){return r.json();}).then(function(){st('Code submitted...');setTimeout(poll,1500);});
};
</script></body></html>`;

profiles.get("/device-login.html", (c) => c.html(LOGIN_PAGE));

profiles.get("/", (c) => {
  const active = getActiveProfile();
  return c.json({
    profiles: listProfiles().map(sanitize),
    activeId: active?.id ?? null,
  });
});

profiles.post("/mut", async (c) => {
  const body = await c.req.json<{ label?: string; mut?: string }>().catch(() => ({} as any));
  const mut = (body.mut || "").trim();
  if (mut.length < 20) return c.json({ error: "Invalid Music-User-Token" }, 400);
  const p = addMutProfile(body.label || "", mut);
  return c.json({ ok: true, profile: sanitize(p) });
});

profiles.post("/device", async (c) => {
  const body = await c.req.json<{ label?: string; email?: string }>().catch(() => ({} as any));
  const email = (body.email || "").trim();
  if (!email.includes("@")) return c.json({ error: "Valid email required" }, 400);
  const p = addDeviceProfile(body.label || "", email);
  return c.json({ ok: true, profile: sanitize(p) });
});

profiles.post("/:id/activate", (c) => {
  const id = c.req.param("id");
  const ok = activateProfile(id);
  if (!ok) return c.json({ error: "not_found" }, 404);
  const p = getProfile(id);
  // Hand the MUT back to the TV client (same LAN trust as the rest
  // of this API) so it can sync its local catalog token on switch.
  return c.json({ ok: true, mut: p?.type === "mut" ? p.mut : undefined });
});

profiles.delete("/:id", (c) => {
  const r = deleteProfile(c.req.param("id"));
  if (!r.ok) return c.json({ error: r.error }, r.error === "not_found" ? 404 : 400);
  return c.json({ ok: true });
});

// ── Device login job (Hiro subprocess, interactive 2FA) ──────
// Password goes only into a 0600 temp file that is deleted when
// the process exits. Output is redacted + capped before serving.
interface LoginJob {
  id: string;
  email: string;
  label?: string;
  state: "starting" | "waiting_code" | "done" | "failed";
  output: string;
  exitCode: number | null;
  proc: ChildProcess | null;
  pwfile: string;
  password: string;
  createdAt: number;
}
const jobs = new Map<string, LoginJob>();

function redact(job: LoginJob, s: string): string {
  let out = s;
  if (job.password) out = out.split(job.password).join("***");
  return out;
}

function pruneJobs() {
  const now = Date.now();
  for (const [id, j] of jobs) {
    if (now - j.createdAt > 10 * 60 * 1000 && j.exitCode !== null) jobs.delete(id);
  }
}

profiles.post("/device/login", async (c) => {
  pruneJobs();
  const body = await c.req.json<{ email?: string; password?: string; label?: string }>()
    .catch(() => ({} as any));
  const email = (body.email || "").trim();
  const password = body.password || "";
  if (!email.includes("@") || !password) {
    return c.json({ error: "email and password required" }, 400);
  }
  if (!fs.existsSync(HIRO_BIN)) {
    return c.json({ error: "hiro binary not found on server" }, 503);
  }
  const id = String(jobs.size + 1) + "-" + Date.now().toString(36);
  const pwfile = path.join(os.tmpdir(), `hiro-pw-${id}.txt`);
  fs.writeFileSync(pwfile, password, { mode: 0o600 });
  const job: LoginJob = {
    id, email, label: body.label, state: "starting", output: "",
    exitCode: null, proc: null, pwfile, password, createdAt: Date.now(),
  };
  jobs.set(id, job);
  const cleanup = () => { try { fs.unlinkSync(pwfile); } catch (_) {} };
  try {
    const proc = spawn(HIRO_BIN, [
      "login", "--email", email, "--state", HIRO_STATE,
      "--password-file", pwfile,
    ], { cwd: path.dirname(HIRO_STATE), stdio: ["pipe", "pipe", "pipe"] });
    job.proc = proc;
    const onData = (d: any) => {
      job.output = redact(job, job.output + d.toString()).slice(-6000);
      const low = job.output.toLowerCase();
      if (job.exitCode === null &&
          (low.includes("two-factor") || low.includes("two factor") ||
           low.includes("verification code") || low.includes("enter the 6") ||
           low.includes("2fa"))) {
        job.state = "waiting_code";
      }
    };
    proc.stdout?.on("data", onData);
    proc.stderr?.on("data", onData);
    proc.on("error", (e) => {
      job.exitCode = -1;
      job.state = "failed";
      job.output += String(e);
      cleanup();
    });
    proc.on("close", (code) => {
      job.exitCode = code ?? -1;
      cleanup();
      if (code === 0) {
        job.state = "done";
        const p = addDeviceProfile(job.label || "", email);
        activateProfile(p.id);
      } else {
        job.state = "failed";
      }
    });
  } catch (e: any) {
    cleanup();
    jobs.delete(id);
    return c.json({ error: "failed to start login: " + e.message }, 500);
  }
  return c.json({ jobId: id, state: job.state });
});

profiles.get("/device/login/:jobId", (c) => {
  const job = jobs.get(c.req.param("jobId"));
  if (!job) return c.json({ error: "not_found" }, 404);
  return c.json({
    jobId: job.id,
    state: job.state,
    exitCode: job.exitCode,
    outputTail: job.output.slice(-1500),
  });
});

profiles.post("/device/login/:jobId/code", async (c) => {
  const job = jobs.get(c.req.param("jobId"));
  if (!job) return c.json({ error: "not_found" }, 404);
  if (job.exitCode !== null || !job.proc?.stdin) {
    return c.json({ error: "login process already finished" }, 409);
  }
  const body = await c.req.json<{ code?: string }>().catch(() => ({} as any));
  const code = (body.code || "").trim();
  if (!/^\d{6}$/.test(code)) return c.json({ error: "6-digit code required" }, 400);
  job.proc.stdin.write(code + "\n");
  job.state = "starting";
  return c.json({ ok: true });
});

export default profiles;
