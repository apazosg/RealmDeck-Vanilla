#!/usr/bin/env node
import { randomUUID } from "node:crypto";
import { existsSync } from "node:fs";

if (existsSync(".env.local")) process.loadEnvFile(".env.local");

const fail = (message) => { console.error(message); process.exit(1); };
const [email, amountText, ...options] = process.argv.slice(2);
if (!email || !/^\S+@\S+\.\S+$/.test(email) || !amountText || !/^\d+(?:\.\d{1,2})?$/.test(amountText) || Number(amountText) <= 0) {
  fail("Usage: npm run assistant:credit -- EMAIL EUROS [--eur-usd RATE] [--reference REF]");
}

let eurUsd;
let fxDate;
let reference = randomUUID();
for (let i = 0; i < options.length; i++) {
  const option = options[i];
  const value = options[++i];
  if (!value) fail(`Missing value for ${option}`);
  if (option === "--eur-usd" && Number.isFinite(Number(value)) && Number(value) > 0) {
    eurUsd = Number(value);
    fxDate = new Date().toISOString().slice(0, 10);
  } else if (option === "--reference") reference = value;
  else fail(`Invalid option: ${option}`);
}

if (eurUsd === undefined) {
  const response = await fetch("https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml");
  if (!response.ok) fail(`ECB exchange rate request failed (${response.status})`);
  const xml = await response.text();
  const date = /<Cube\s+time=(['"])(\d{4}-\d{2}-\d{2})\1/.exec(xml)?.[2];
  const rate = /<Cube\s+currency=(['"])USD\1\s+rate=(['"])([0-9.]+)\2/.exec(xml)?.[3];
  if (!date || !rate || !Number.isFinite(Number(rate)) || Number(rate) <= 0) fail("Could not read EUR/USD rate from ECB feed");
  eurUsd = Number(rate);
  fxDate = date;
}

const url = process.env.SUPABASE_URL?.replace(/\/$/, "");
const key = process.env.SUPABASE_SERVICE_ROLE_KEY;
const creditsPerUsd = process.env.ASSISTANT_CREDITS_PER_USD;
if (!url || !key || !/^\d+$/.test(creditsPerUsd ?? "") || BigInt(creditsPerUsd) <= 0n) {
  fail("SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY and positive ASSISTANT_CREDITS_PER_USD are required");
}

const headers = { apikey: key, "Content-Type": "application/json" };
if (!key.startsWith("sb_secret_")) headers.Authorization = `Bearer ${key}`;
const api = async (path, init = {}) => {
  const response = await fetch(`${url}${path}`, { ...init, headers: { ...headers, ...init.headers } });
  const text = await response.text();
  let body;
  try { body = text ? JSON.parse(text) : null; } catch { body = null; }
  return { response, body };
};

const created = await api("/auth/v1/admin/users", {
  method: "POST",
  body: JSON.stringify({ email, email_confirm: false }),
});
const authError = JSON.stringify(created.body).toLowerCase();
if (!created.response.ok && !(created.response.status === 422 && (authError.includes("already") || authError.includes("email_exists")))) {
  fail(`Supabase Auth user creation failed (${created.response.status})`);
}

const grant = await api("/rest/v1/rpc/assistant_grant_manual_credits", {
  method: "POST",
  headers: { "Content-Profile": "wowforeverassistant", "Accept-Profile": "wowforeverassistant" },
  body: JSON.stringify({
    p_email: email,
    p_amount_eur: amountText,
    p_eur_usd: String(eurUsd),
    p_fx_date: fxDate,
    p_credits_per_usd: creditsPerUsd,
    p_reference: reference,
  }),
});
if (!grant.response.ok || !grant.body || typeof grant.body !== "object") {
  fail(`Manual credit grant failed (${grant.response.status}): ${grant.body?.message ?? "unknown error"}`);
}
console.log(JSON.stringify({
  email,
  amountEUR: amountText,
  budgetEUR: (Number(amountText) * 0.6).toFixed(2),
  costFraction: 0.6,
  EURUSD: eurUsd,
  fxDate,
  credits: grant.body.credits,
  balance: grant.body.balance,
  reference: grant.body.reference,
  alreadyApplied: grant.body.already_applied,
}, null, 2));
