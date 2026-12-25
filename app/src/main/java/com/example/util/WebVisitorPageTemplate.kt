package com.example.util

import android.content.Context
import com.example.R
import com.google.firebase.FirebaseApp

object WebVisitorPageTemplate {

    data class FirebaseWebConfig(
        val apiKey: String,
        val projectId: String,
        val storageBucket: String,
        val messagingSenderId: String,
        val databaseId: String
    ) {
        val authDomain: String
            get() = "$projectId.firebaseapp.com"
    }

    fun readCurrentConfig(context: Context): FirebaseWebConfig {
        val options = FirebaseApp.getInstance().options
        val databaseId = context.applicationContext.getString(R.string.firestore_database_id)
        return FirebaseWebConfig(
            apiKey = options.apiKey,
            projectId = options.projectId.orEmpty(),
            storageBucket = options.storageBucket.orEmpty(),
            messagingSenderId = options.gcmSenderId.orEmpty(),
            databaseId = databaseId
        )
    }

    fun buildFirebaseSnippet(context: Context): String {
        val cfg = readCurrentConfig(context)
        return """
import { initializeApp } from "https://www.gstatic.com/firebasejs/10.12.5/firebase-app.js";
import { getFirestore } from "https://www.gstatic.com/firebasejs/10.12.5/firebase-firestore.js";

const firebaseConfig = {
  apiKey: "${cfg.apiKey}",
  authDomain: "${cfg.authDomain}",
  projectId: "${cfg.projectId}",
  storageBucket: "${cfg.storageBucket}",
  messagingSenderId: "${cfg.messagingSenderId}"
};

const app = initializeApp(firebaseConfig);
const db = getFirestore(app, "${cfg.databaseId}");
        """.trimIndent()
    }

    fun buildCompleteIndexHtml(context: Context, defaultDoorId: String): String {
        val cfg = readCurrentConfig(context)
        val safeDefaultDoor = defaultDoorId.trim().replace(Regex("[^a-zA-Z0-9_\\-]"), "").ifEmpty { "front-door" }
        return """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>Smart QR Doorbell</title>
  <script src="https://unpkg.com/peerjs@1.5.4/dist/peerjs.min.js"></script>
  <style>
    * { box-sizing: border-box; margin: 0; padding: 0; }
    body {
      font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif;
      background: #0f172a;
      color: #f8fafc;
      min-height: 100vh;
      padding: 20px 16px 40px;
      display: flex;
      justify-content: center;
    }
    .wrap { width: 100%; max-width: 460px; display: flex; flex-direction: column; gap: 16px; }
    .card {
      background: #1e293b;
      border: 1px solid #334155;
      border-radius: 18px;
      padding: 18px;
      display: flex;
      flex-direction: column;
      gap: 12px;
    }
    h1 { font-size: 22px; }
    .sub { color: #94a3b8; font-size: 13px; }
    label { font-size: 13px; color: #cbd5e1; display: block; margin-bottom: 4px; }
    input, select, textarea {
      width: 100%;
      padding: 11px 12px;
      border-radius: 10px;
      border: 1px solid #475569;
      background: #0f172a;
      color: #f8fafc;
      font-size: 15px;
    }
    .row { display: flex; gap: 10px; }
    button {
      flex: 1;
      border: none;
      border-radius: 12px;
      padding: 13px 14px;
      font-size: 15px;
      font-weight: 600;
      cursor: pointer;
    }
    .btn-call { background: #10b981; color: #052e16; }
    .btn-end { background: #ef4444; color: #ffffff; display: none; }
    .btn-send { background: #14b8a6; color: #042f2e; }
    button:disabled { opacity: 0.55; cursor: not-allowed; }
    .status { font-size: 13px; color: #5eead4; min-height: 18px; }
    .messages { display: flex; flex-direction: column; gap: 6px; max-height: 320px; overflow-y: auto; }
    .msg {
      padding: 8px 11px;
      border-radius: 14px;
      font-size: 14px;
      max-width: 82%;
      min-width: 100px;
      line-height: 1.35;
    }
    .msg.visitor { background: #334155; align-self: flex-end; border-bottom-right-radius: 4px; }
    .msg.owner { background: #0f766e; align-self: flex-start; border-bottom-left-radius: 4px; }
    .meta { font-size: 11px; color: #cbd5e1; margin-bottom: 2px; font-weight: 600; }
    .time { font-size: 10px; color: #94a3b8; margin-top: 3px; text-align: right; }
    .msg.owner .time { color: #ccfbf1; opacity: 0.85; }
    audio { display: none; }
  </style>
</head>
<body>
  <div class="wrap">
    <div class="card">
      <h1>Smart QR Doorbell</h1>
      <div id="doorLabel" class="sub">Door: $safeDefaultDoor</div>

      <div>
        <label for="visitorName">Your Name</label>
        <input id="visitorName" type="text" placeholder="e.g. Alex" maxlength="80" />
      </div>

      <div>
        <label for="reason">Reason for Visit</label>
        <select id="reason">
          <option value="Delivery">Delivery</option>
          <option value="Guest">Guest</option>
          <option value="Service">Service</option>
          <option value="Other">Other</option>
        </select>
      </div>

      <div class="row">
        <button id="callBtn" class="btn-call">Ring / Audio Call</button>
        <button id="endCallBtn" class="btn-end">End Call</button>
      </div>
      <div id="callStatus" class="status">Ready to call</div>
      <audio id="remoteAudio" autoplay playsinline></audio>
    </div>

    <div class="card">
      <div>
        <label for="msgText">Leave a Message</label>
        <textarea id="msgText" rows="3" placeholder="Type a message for the resident..." maxlength="1000"></textarea>
      </div>
      <button id="sendBtn" class="btn-send">Send Message</button>
      <div id="msgStatus" class="status"></div>
    </div>

    <div class="card">
      <strong>Messages</strong>
      <div id="messagesList" class="messages">
        <div class="sub">Send a message to start chatting with the resident.</div>
      </div>
    </div>
  </div>

  <script type="module">
    import { initializeApp } from "https://www.gstatic.com/firebasejs/10.12.5/firebase-app.js";
    import {
      getFirestore, collection, addDoc, doc, onSnapshot, query, where, updateDoc, serverTimestamp
    } from "https://www.gstatic.com/firebasejs/10.12.5/firebase-firestore.js";

    const params = new URLSearchParams(window.location.search);
    const doorId = (params.get("door") || "$safeDefaultDoor").trim().replace(/[^a-zA-Z0-9_\-]/g, "") || "$safeDefaultDoor";
    const targetPeerId = "doorbell-" + doorId;
    document.getElementById("doorLabel").textContent = "Door: " + doorId;

    const firebaseConfig = {
      apiKey: "${cfg.apiKey}",
      authDomain: "${cfg.authDomain}",
      projectId: "${cfg.projectId}",
      storageBucket: "${cfg.storageBucket}",
      messagingSenderId: "${cfg.messagingSenderId}"
    };
    const app = initializeApp(firebaseConfig);
    const db = getFirestore(app, "${cfg.databaseId}");

    const callBtn = document.getElementById("callBtn");
    const endCallBtn = document.getElementById("endCallBtn");
    const callStatus = document.getElementById("callStatus");
    const remoteAudio = document.getElementById("remoteAudio");
    const sendBtn = document.getElementById("sendBtn");
    const msgStatus = document.getElementById("msgStatus");
    const messagesList = document.getElementById("messagesList");

    let peer = null;
    let activeMediaCall = null;
    let activeDataConn = null;
    let localStream = null;
    let activeCallDocRef = null;
    let unsubscribeCallDoc = null;

    function getVisitorName() {
      return (document.getElementById("visitorName").value || "").trim() || "Visitor";
    }
    function getReason() {
      return document.getElementById("reason").value || "Other";
    }

    function escapeHtml(str) {
      return String(str).replace(/[&<>"']/g, (c) => ({ "&":"&amp;","<":"&lt;",">":"&gt;","\"":"&quot;","'":"&#39;" }[c]));
    }

    function extractMillis(val) {
      if (!val) return null;
      if (typeof val.toMillis === "function") return val.toMillis();
      if (typeof val.seconds === "number") return val.seconds * 1000 + Math.floor((val.nanoseconds || 0) / 1e6);
      if (typeof val === "number") return val < 1e10 ? val * 1000 : val;
      if (typeof val === "string") {
        const parsed = Date.parse(val);
        return Number.isNaN(parsed) ? null : parsed;
      }
      return null;
    }

    function formatTime(ms) {
      const date = new Date(ms || Date.now());
      const now = new Date();
      const sameDay = date.toDateString() === now.toDateString();
      return sameDay
        ? date.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })
        : date.toLocaleString([], { month: "short", day: "numeric", hour: "numeric", minute: "2-digit" });
    }

    // Strict session-only chat: every QR scan / page open gets a brand new in-memory sessionId
    // (never saved to localStorage/sessionStorage) so previous or concurrent visitors' chats are never shown.
    function createSessionId() {
      if (window.crypto && typeof window.crypto.randomUUID === "function") {
        return "sess_" + window.crypto.randomUUID().replace(/-/g, "");
      }
      return "sess_" + Date.now().toString(36) + "_" + Math.random().toString(36).slice(2, 12);
    }
    const sessionId = createSessionId();

    const sessionMessagesQuery = query(
      collection(db, "doors", doorId, "messages"),
      where("sessionId", "==", sessionId)
    );

    // Real-time two-way messages listener scoped strictly to this visitor session
    onSnapshot(sessionMessagesQuery, (snap) => {
      const items = snap.docs
        .map((d) => {
          const m = d.data();
          if (m.sessionId !== sessionId) return null;
          const ms = extractMillis(m.createdAt || m.timestamp);
          const pending = d.metadata && d.metadata.hasPendingWrites && ms === null;
          return { id: d.id, data: m, ms, pending };
        })
        .filter(Boolean);

      if (items.length === 0) {
        messagesList.innerHTML = '<div class="sub">Send a message to start chatting with the resident.</div>';
        return;
      }

      const maxConfirmed = items.reduce((acc, it) => (!it.pending && it.ms && it.ms > acc ? it.ms : acc), 0);
      items.sort((a, b) => {
        const ta = a.pending ? Math.max(Date.now(), maxConfirmed + 1) : (a.ms ?? 0);
        const tb = b.pending ? Math.max(Date.now(), maxConfirmed + 1) : (b.ms ?? 0);
        return ta !== tb ? ta - tb : a.id.localeCompare(b.id);
      });

      messagesList.innerHTML = items.map(({ data: m, ms }) => {
        const isOwner = String(m.sender || "").toLowerCase() === "owner";
        const who = isOwner ? "Resident (Owner)" : (m.visitorName || "Visitor") + " • " + (m.reason || "Other");
        return '<div class="msg ' + (isOwner ? "owner" : "visitor") + '">' +
          '<div class="meta">' + escapeHtml(who) + '</div>' +
          '<div>' + escapeHtml(m.text || m.message || "") + '</div>' +
          '<div class="time">' + escapeHtml(formatTime(ms)) + '</div></div>';
      }).join("");
      messagesList.scrollTop = messagesList.scrollHeight;
    }, (err) => {
      msgStatus.textContent = "Unable to sync messages: " + err.message;
    });

    sendBtn.addEventListener("click", async () => {
      const textEl = document.getElementById("msgText");
      const text = textEl.value.trim();
      if (!text) return;
      sendBtn.disabled = true;
      msgStatus.textContent = "Sending message...";
      try {
        await addDoc(collection(db, "doors", doorId, "messages"), {
          visitorName: getVisitorName(),
          reason: getReason(),
          text: text,
          sender: "visitor",
          sessionId: sessionId,
          createdAt: serverTimestamp()
        });
        textEl.value = "";
        msgStatus.textContent = "Message sent!";
      } catch (err) {
        msgStatus.textContent = "Failed to send: " + err.message;
      } finally {
        sendBtn.disabled = false;
      }
    });

    function cleanupCallUi(statusText) {
      if (unsubscribeCallDoc) { unsubscribeCallDoc(); unsubscribeCallDoc = null; }
      activeCallDocRef = null;
      if (localStream) {
        localStream.getTracks().forEach((t) => { try { t.stop(); } catch (_) {} });
        localStream = null;
      }
      if (activeMediaCall) {
        try {
          const pc = activeMediaCall.peerConnection;
          if (pc) pc.close();
          activeMediaCall.close();
        } catch (_) {}
        activeMediaCall = null;
      }
      if (activeDataConn) {
        try { activeDataConn.close(); } catch (_) {}
        activeDataConn = null;
      }
      remoteAudio.srcObject = null;
      callBtn.style.display = "block";
      callBtn.disabled = false;
      endCallBtn.style.display = "none";
      callStatus.textContent = statusText || "Ready to call";
    }

    async function hangupFromWeb(statusText) {
      const ref = activeCallDocRef;
      if (activeDataConn && activeDataConn.open) {
        try { activeDataConn.send({ type: "call-ended", action: "hangup", status: "ended" }); } catch (_) {}
      }
      cleanupCallUi(statusText || "Call ended");
      if (ref) {
        try {
          await updateDoc(ref, { status: "ended", updatedAt: serverTimestamp() });
        } catch (_) {}
      }
    }

    function ensurePeer() {
      return new Promise((resolve, reject) => {
        if (peer && !peer.destroyed && peer.open) {
          resolve(peer);
          return;
        }
        if (peer) { try { peer.destroy(); } catch (_) {} }
        peer = new Peer({
          config: {
            iceServers: [
              { urls: "stun:stun.l.google.com:19302" },
              { urls: "stun:stun1.l.google.com:19302" }
            ]
          }
        });
        peer.on("open", () => resolve(peer));
        peer.on("connection", (conn) => {
          conn.on("data", (data) => {
            if (data && (data.type === "call-ended" || data.action === "hangup" || data.status === "declined" || data.status === "ended")) {
              cleanupCallUi(data.status === "declined" ? "Call declined by resident" : "Call ended by resident");
            }
          });
        });
        peer.on("error", (err) => reject(err));
      });
    }

    callBtn.addEventListener("click", async () => {
      callBtn.disabled = true;
      callStatus.textContent = "Requesting microphone...";
      try {
        localStream = await navigator.mediaDevices.getUserMedia({ audio: true, video: false });
        callStatus.textContent = "Connecting to doorbell...";
        const p = await ensurePeer();

        // 1. Write ringing doc to Firestore & watch for instant answer/decline/end from Android
        activeCallDocRef = await addDoc(collection(db, "doors", doorId, "calls"), {
          visitorName: getVisitorName(),
          reason: getReason(),
          status: "ringing",
          createdAt: serverTimestamp()
        });
        unsubscribeCallDoc = onSnapshot(activeCallDocRef, (snap) => {
          const data = snap.data();
          if (!data) return;
          if (data.status === "answered") {
            callStatus.textContent = "Connected with resident";
          } else if (data.status === "declined") {
            cleanupCallUi("Call declined by resident");
          } else if (data.status === "ended") {
            cleanupCallUi("Call ended");
          }
        });

        // 2. Open PeerJS DataConnection for instant hangup signaling
        activeDataConn = p.connect(targetPeerId, { reliable: true });
        activeDataConn.on("data", (data) => {
          if (data && (data.type === "call-ended" || data.action === "hangup" || data.status === "declined" || data.status === "ended")) {
            cleanupCallUi(data.status === "declined" ? "Call declined by resident" : "Call ended by resident");
          }
        });

        // 3. Place PeerJS audio call
        activeMediaCall = p.call(targetPeerId, localStream, {
          metadata: { visitorName: getVisitorName(), reason: getReason() }
        });
        callBtn.style.display = "none";
        endCallBtn.style.display = "block";
        callStatus.textContent = "Ringing resident...";

        activeMediaCall.on("stream", (remoteStream) => {
          remoteAudio.srcObject = remoteStream;
          remoteAudio.play().catch(() => {});
          callStatus.textContent = "Connected with resident";
          remoteStream.getTracks().forEach((t) => {
            t.addEventListener("ended", () => cleanupCallUi("Call ended"));
          });
        });
        activeMediaCall.on("close", () => cleanupCallUi("Call ended"));
        activeMediaCall.on("error", () => cleanupCallUi("Call ended"));
        if (activeMediaCall.peerConnection) {
          activeMediaCall.peerConnection.addEventListener("connectionstatechange", () => {
            const st = activeMediaCall && activeMediaCall.peerConnection && activeMediaCall.peerConnection.connectionState;
            if (st === "closed" || st === "failed" || st === "disconnected") {
              cleanupCallUi("Call ended");
            }
          });
        }
      } catch (err) {
        cleanupCallUi("Call error: " + (err && err.message ? err.message : err));
      }
    });

    endCallBtn.addEventListener("click", () => {
      hangupFromWeb("Call ended");
    });

    window.addEventListener("beforeunload", () => {
      if (activeDataConn && activeDataConn.open) {
        try { activeDataConn.send({ type: "call-ended", action: "hangup", status: "ended" }); } catch (_) {}
      }
    });
  </script>
</body>
</html>
"""
    }
}
