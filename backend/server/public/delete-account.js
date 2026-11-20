// Web account deletion (Google Play requires a way to delete the account outside the app).
"use strict";
const $ = (id) => document.getElementById(id);
const messages = {
  invalid_email: "That email address doesn't look right.",
  rate_limited: "Too many requests. Wait a minute and try again.",
  email_failed: "We couldn't send the email. Try again later.",
  invalid_code: "That code is wrong.",
  code_expired: "That code has expired. Ask for a new one.",
  too_many_attempts: "Too many wrong codes. Ask for a new one.",
};

async function call(method, path, body, token) {
  const headers = { "content-type": "application/json" };
  if (token) headers.authorization = "Bearer " + token;
  const res = await fetch(path, { method, headers, body: body ? JSON.stringify(body) : undefined });
  const data = await res.json().catch(() => ({}));
  if (!res.ok) throw new Error(messages[data.error] || "Something went wrong (" + res.status + ").");
  return data;
}

function status(text) { $("status").textContent = text; }

$("send").addEventListener("click", async () => {
  $("send").disabled = true;
  status("");
  try {
    await call("POST", "/v1/auth/code", { email: $("email").value });
    $("step-code").hidden = false;
    $("code").focus();
    status("We sent a code to that address.");
  } catch (e) { status(e.message); }
  $("send").disabled = false;
});

$("delete").addEventListener("click", async () => {
  if (!confirm("Delete this EngiLoop account? This can't be undone.")) return;
  $("delete").disabled = true;
  status("");
  try {
    const session = await call("POST", "/v1/auth/verify", { email: $("email").value, code: $("code").value.trim() });
    await call("DELETE", "/v1/account", null, session.access_token);
    $("step-email").hidden = true;
    $("step-code").hidden = true;
    status("Your account has been deleted.");
  } catch (e) { status(e.message); $("delete").disabled = false; }
});
