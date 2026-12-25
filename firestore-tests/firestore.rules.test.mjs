import test, { after, before, beforeEach } from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import {
  assertFails,
  assertSucceeds,
  initializeTestEnvironment,
} from "@firebase/rules-unit-testing";
import {
  arrayUnion,
  collection,
  deleteDoc,
  doc,
  getDoc,
  getDocs,
  query,
  serverTimestamp,
  setDoc,
  Timestamp,
  updateDoc,
  writeBatch,
  where,
} from "firebase/firestore";

const PROJECT_ID = "comet-rules-test";
const RULES_PATH = path.resolve(process.cwd(), "..", "firestore.rules");

let testEnv;

const futureTs = (days = 10) => Timestamp.fromMillis(Date.now() + days * 86_400_000);
const pastTs = (days = 1) => Timestamp.fromMillis(Date.now() - days * 86_400_000);

async function seedUsersAndPlaylist() {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    const past = pastTs(5);
    const future = futureTs(14);

    // Owner (active timed pass)
    await setDoc(doc(db, "user_access/owner"), {
      userId: "owner",
      email: "owner@example.com",
      displayName: "Owner",
      accessStatus: "approved",
      accessGrantedAt: past,
      accessExpiresAt: future,
      createdAt: past,
      updatedAt: past,
    });
    // Active member (lifetime pass - no accessExpiresAt)
    await setDoc(doc(db, "user_access/member"), {
      userId: "member",
      email: "member@example.com",
      displayName: "Member",
      accessStatus: "approved",
      accessGrantedAt: past,
      createdAt: past,
      updatedAt: past,
    });
    // Active non-member (active timed pass)
    await setDoc(doc(db, "user_access/outsider"), {
      userId: "outsider",
      email: "outsider@example.com",
      displayName: "Outsider",
      accessStatus: "approved",
      accessGrantedAt: past,
      accessExpiresAt: future,
      createdAt: past,
      updatedAt: past,
    });
    // Expired member
    await setDoc(doc(db, "user_access/expiredMember"), {
      userId: "expiredMember",
      email: "expired@example.com",
      displayName: "Expired",
      accessStatus: "approved",
      accessGrantedAt: pastTs(30),
      accessExpiresAt: pastTs(1),
      createdAt: pastTs(30),
      updatedAt: pastTs(2),
    });
    // Revoked member
    await setDoc(doc(db, "user_access/revokedMember"), {
      userId: "revokedMember",
      email: "revoked@example.com",
      displayName: "Revoked",
      accessStatus: "revoked",
      accessGrantedAt: pastTs(30),
      accessExpiresAt: future,
      createdAt: pastTs(30),
      updatedAt: pastTs(2),
    });
    // Pending user
    await setDoc(doc(db, "user_access/pendingUser"), {
      userId: "pendingUser",
      email: "pending@example.com",
      displayName: "Pending",
      accessStatus: "pending",
      createdAt: past,
      updatedAt: past,
    });
    // Admin
    await setDoc(doc(db, "admins/admin"), {
      email: "admin@example.com",
      grantedBy: "bootstrap",
      createdAt: past,
    });

    // Collaborative playlist owned by `owner` with `member`, `expiredMember`, `revokedMember`
    await setDoc(doc(db, "collab_playlists/pl_1"), {
      id: "pl_1",
      title: "Road Trip",
      ownerId: "owner",
      ownerName: "Owner",
      memberIds: ["owner", "member", "expiredMember", "revokedMember"],
      memberNames: {
        owner: "Owner",
        member: "Member",
        expiredMember: "Expired",
        revokedMember: "Revoked",
      },
      inviteCode: "ABCD2345",
      inviteEnabled: true,
      createdAt: past,
      updatedAt: past,
    });
    await setDoc(doc(db, "collab_playlist_invites/ABCD2345"), {
      code: "ABCD2345",
      playlistId: "pl_1",
      playlistTitle: "Road Trip",
      ownerId: "owner",
      active: true,
      createdAt: past,
      updatedAt: past,
    });
    await setDoc(doc(db, "collab_playlists/pl_1/items/it_1"), {
      videoId: "vid1",
      title: "Song One",
      artist: "Artist One",
      addedByUid: "owner",
      addedByName: "Owner",
      sortKey: "i",
      addedAt: past,
      updatedAt: past,
    });
    await setDoc(doc(db, "rate_limits/owner_recognise"), {
      timestampsMs: [Date.now()],
      updatedAtMs: Date.now(),
    });
  });
}

before(async () => {
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules: fs.readFileSync(RULES_PATH, "utf8"),
      host: process.env.EMULATOR_HOST || "127.0.0.1",
      port: Number(process.env.EMULATOR_PORT || 8080),
    },
  });
});

beforeEach(async () => {
  await testEnv.clearFirestore();
  await seedUsersAndPlaylist();
});

after(async () => {
  if (testEnv) await testEnv.cleanup();
});

test("renewal request allows accessRequestedAt + note but blocks status/expiry self-edit", async () => {
  const ownerDb = testEnv.authenticatedContext("owner").firestore();
  await assertSucceeds(
    updateDoc(doc(ownerDb, "user_access/owner"), {
      accessRequestedAt: serverTimestamp(),
      paymentNote: "Please renew",
      updatedAt: serverTimestamp(),
    }),
  );
  await assertFails(
    updateDoc(doc(ownerDb, "user_access/owner"), {
      accessExpiresAt: futureTs(365),
      updatedAt: serverTimestamp(),
    }),
  );
  await assertFails(
    updateDoc(doc(ownerDb, "user_access/owner"), {
      accessStatus: "approved",
      durationLabel: "Lifetime",
      updatedAt: serverTimestamp(),
    }),
  );
  const expiredDb = testEnv.authenticatedContext("expiredMember").firestore();
  await assertFails(
    updateDoc(doc(expiredDb, "user_access/expiredMember"), {
      accessExpiresAt: futureTs(30),
      updatedAt: serverTimestamp(),
    }),
  );
});

test("active members can read/list playlist and non-members/expired/revoked/pending cannot", async () => {
  const ownerDb = testEnv.authenticatedContext("owner").firestore();
  const memberDb = testEnv.authenticatedContext("member").firestore();
  const outsiderDb = testEnv.authenticatedContext("outsider").firestore();
  const expiredDb = testEnv.authenticatedContext("expiredMember").firestore();
  const revokedDb = testEnv.authenticatedContext("revokedMember").firestore();
  const pendingDb = testEnv.authenticatedContext("pendingUser").firestore();

  await assertSucceeds(getDoc(doc(ownerDb, "collab_playlists/pl_1")));
  await assertSucceeds(getDoc(doc(memberDb, "collab_playlists/pl_1")));
  await assertSucceeds(
    getDocs(query(collection(memberDb, "collab_playlists"), where("memberIds", "array-contains", "member"))),
  );

  await assertFails(getDoc(doc(outsiderDb, "collab_playlists/pl_1")));
  await assertFails(getDoc(doc(expiredDb, "collab_playlists/pl_1")));
  await assertFails(getDoc(doc(revokedDb, "collab_playlists/pl_1")));
  await assertFails(getDoc(doc(pendingDb, "collab_playlists/pl_1")));

  // Items are also strictly blocked for non-members and expired/revoked users
  await assertFails(getDoc(doc(outsiderDb, "collab_playlists/pl_1/items/it_1")));
  await assertFails(getDoc(doc(expiredDb, "collab_playlists/pl_1/items/it_1")));
  await assertFails(getDoc(doc(revokedDb, "collab_playlists/pl_1/items/it_1")));
});

test("concurrent song additions, reorder, and removal work for active members and block spoofing", async () => {
  const ownerDb = testEnv.authenticatedContext("owner").firestore();
  const memberDb = testEnv.authenticatedContext("member").firestore();

  // Two distinct item writes succeed concurrently without overwriting each other
  await assertSucceeds(
    Promise.all([
      setDoc(doc(ownerDb, "collab_playlists/pl_1/items/it_2"), {
        videoId: "vid2",
        title: "Track Two",
        artist: "A",
        addedByUid: "owner",
        addedByName: "Owner",
        sortKey: "j",
        addedAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      }),
      setDoc(doc(memberDb, "collab_playlists/pl_1/items/it_3"), {
        videoId: "vid3",
        title: "Track Three",
        artist: "B",
        addedByUid: "member",
        addedByName: "Member",
        sortKey: "k",
        addedAt: serverTimestamp(),
        updatedAt: serverTimestamp(),
      }),
    ]),
  );

  // Spoofing addedByUid fails
  await assertFails(
    setDoc(doc(memberDb, "collab_playlists/pl_1/items/it_spoof"), {
      videoId: "vid4",
      title: "Spoof",
      artist: "C",
      addedByUid: "owner",
      addedByName: "Owner",
      sortKey: "l",
      addedAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    }),
  );

  // Reorder updating only sortKey + updatedAt succeeds
  await assertSucceeds(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1"), {
      sortKey: "m",
      updatedAt: serverTimestamp(),
    }),
  );

  // Tampering with title or addedByUid during reorder fails
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1"), {
      sortKey: "a",
      title: "Hacked",
      updatedAt: serverTimestamp(),
    }),
  );

  // Deleting an item works for active member
  await assertSucceeds(deleteDoc(doc(memberDb, "collab_playlists/pl_1/items/it_2")));
});

test("invite lookup works by code, denies listing, allows active self-join, and blocks revoked invite", async () => {
  const outsiderDb = testEnv.authenticatedContext("outsider").firestore();
  const expiredDb = testEnv.authenticatedContext("expiredMember").firestore();
  const ownerDb = testEnv.authenticatedContext("owner").firestore();

  // Can get invite by exact code; cannot list all invites
  await assertSucceeds(getDoc(doc(outsiderDb, "collab_playlist_invites/ABCD2345")));
  await assertFails(getDocs(collection(outsiderDb, "collab_playlist_invites")));
  await assertFails(getDoc(doc(expiredDb, "collab_playlist_invites/ABCD2345")));

  // Active outsider can self-join directly using active invite code
  await assertSucceeds(
    updateDoc(doc(outsiderDb, "collab_playlists/pl_1"), {
      memberIds: arrayUnion("outsider"),
      "memberNames.outsider": "Outsider",
      lastJoinCode: "ABCD2345",
      updatedAt: serverTimestamp(),
    }),
  );

  // Expired user cannot self-join even with active invite code
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), "user_access/expiredJoiner"), {
      userId: "expiredJoiner",
      email: "expiredjoiner@example.com",
      displayName: "ExpiredJoiner",
      accessStatus: "approved",
      accessGrantedAt: pastTs(30),
      accessExpiresAt: pastTs(1),
      createdAt: pastTs(30),
      updatedAt: pastTs(2),
    });
  });
  const expiredJoinerDb = testEnv.authenticatedContext("expiredJoiner").firestore();
  await assertFails(
    updateDoc(doc(expiredJoinerDb, "collab_playlists/pl_1"), {
      memberIds: arrayUnion("expiredJoiner"),
      "memberNames.expiredJoiner": "ExpiredJoiner",
      lastJoinCode: "ABCD2345",
      updatedAt: serverTimestamp(),
    }),
  );

  // After owner revokes invite, joining fails
  await assertSucceeds(
    updateDoc(doc(ownerDb, "collab_playlists/pl_1"), {
      inviteEnabled: false,
      updatedAt: serverTimestamp(),
    }),
  );
  await assertSucceeds(
    updateDoc(doc(ownerDb, "collab_playlist_invites/ABCD2345"), {
      active: false,
      updatedAt: serverTimestamp(),
    }),
  );

  // Another active user trying to join with revoked invite fails
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await setDoc(doc(ctx.firestore(), "user_access/latecomer"), {
      userId: "latecomer",
      email: "late@example.com",
      displayName: "Late",
      accessStatus: "approved",
      accessGrantedAt: pastTs(2),
      accessExpiresAt: futureTs(5),
      createdAt: pastTs(2),
      updatedAt: pastTs(2),
    });
  });
  const lateDb = testEnv.authenticatedContext("latecomer").firestore();
  await assertFails(
    updateDoc(doc(lateDb, "collab_playlists/pl_1"), {
      memberIds: arrayUnion("latecomer"),
      "memberNames.latecomer": "Late",
      lastJoinCode: "ABCD2345",
      updatedAt: serverTimestamp(),
    }),
  );
});

test("only owner manages membership, revokes invite, and deletes playlist", async () => {
  const memberDb = testEnv.authenticatedContext("member").firestore();
  const ownerDb = testEnv.authenticatedContext("owner").firestore();

  // Member cannot rename, revoke invite, remove others, or delete playlist
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1"), {
      title: "Hijacked",
      updatedAt: serverTimestamp(),
    }),
  );
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1"), {
      inviteEnabled: false,
      updatedAt: serverTimestamp(),
    }),
  );
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1"), {
      memberIds: ["owner", "member"],
      updatedAt: serverTimestamp(),
    }),
  );
  await assertFails(deleteDoc(doc(memberDb, "collab_playlists/pl_1")));

  // Owner cannot silently add uninvited UID
  await assertFails(
    updateDoc(doc(ownerDb, "collab_playlists/pl_1"), {
      memberIds: ["owner", "member", "expiredMember", "revokedMember", "outsider"],
      updatedAt: serverTimestamp(),
    }),
  );

  // Owner can remove a member
  await assertSucceeds(
    updateDoc(doc(ownerDb, "collab_playlists/pl_1"), {
      memberIds: ["owner", "member", "revokedMember"],
      memberNames: { owner: "Owner", member: "Member", revokedMember: "Revoked" },
      updatedAt: serverTimestamp(),
    }),
  );

  // Non-owner member can voluntarily leave (removing only self)
  await assertSucceeds(
    updateDoc(doc(memberDb, "collab_playlists/pl_1"), {
      memberIds: ["owner", "revokedMember"],
      memberNames: { owner: "Owner", revokedMember: "Revoked" },
      updatedAt: serverTimestamp(),
    }),
  );

  // Owner can delete playlist
  await assertSucceeds(deleteDoc(doc(ownerDb, "collab_playlists/pl_1")));
});

test("rate_limits collection is strictly denied to all clients including admins", async () => {
  const ownerDb = testEnv.authenticatedContext("owner").firestore();
  const adminDb = testEnv.authenticatedContext("admin").firestore();
  await assertFails(getDoc(doc(ownerDb, "rate_limits/owner_recognise")));
  await assertFails(getDoc(doc(adminDb, "rate_limits/owner_recognise")));
  await assertFails(
    setDoc(doc(adminDb, "rate_limits/owner_recognise"), { timestampsMs: [] }),
  );
});

test("atomic playlist + invite batch creation works for active user and fails for expired/unauthenticated", async () => {
  const activeDb = testEnv.authenticatedContext("outsider", { email: "outsider@example.com" }).firestore();
  const expiredDb = testEnv.authenticatedContext("expiredMember", { email: "expired@example.com" }).firestore();
  const anonDb = testEnv.unauthenticatedContext().firestore();

  const makeBatch = (db, id, code, uid) => {
    const b = writeBatch(db);
    b.set(doc(db, `collab_playlists/${id}`), {
      id,
      title: "Weekend Mix",
      ownerId: uid,
      ownerName: "Listener",
      memberIds: [uid],
      memberNames: { [uid]: "Listener" },
      inviteCode: code,
      inviteEnabled: true,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
    b.set(doc(db, `collab_playlist_invites/${code}`), {
      code,
      playlistId: id,
      playlistTitle: "Weekend Mix",
      ownerId: uid,
      active: true,
      createdAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    });
    return b.commit();
  };

  await assertSucceeds(makeBatch(activeDb, "cp_new_1", "WXYZ6789", "outsider"));
  await assertFails(makeBatch(expiredDb, "cp_new_2", "WXYZ6790", "expiredMember"));
  await assertFails(makeBatch(anonDb, "cp_new_3", "WXYZ6791", "anon"));
});

test("item upvote toggling allows only caller uid and blocks spoofing", async () => {
  const memberDb = testEnv.authenticatedContext("member", { email: "member@example.com" }).firestore();
  const ownerDb = testEnv.authenticatedContext("owner", { email: "owner@example.com" }).firestore();

  await assertSucceeds(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1"), {
      upvoterIds: ["member"],
      updatedAt: serverTimestamp(),
    }),
  );
  // Cannot cast a vote on behalf of another user
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1"), {
      upvoterIds: ["member", "outsider"],
      updatedAt: serverTimestamp(),
    }),
  );
  // Owner can add their own vote while keeping member's vote
  await assertSucceeds(
    updateDoc(doc(ownerDb, "collab_playlists/pl_1/items/it_1"), {
      upvoterIds: ["member", "owner"],
      updatedAt: serverTimestamp(),
    }),
  );
  // Member can remove only their own vote
  await assertSucceeds(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1"), {
      upvoterIds: ["owner"],
      updatedAt: serverTimestamp(),
    }),
  );
  // Member cannot remove owner's vote
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1"), {
      upvoterIds: [],
      updatedAt: serverTimestamp(),
    }),
  );
});

test("comments and activity feed enforce authorship, append-only activity, and active membership", async () => {
  const memberDb = testEnv.authenticatedContext("member", { email: "member@example.com" }).firestore();
  const ownerDb = testEnv.authenticatedContext("owner", { email: "owner@example.com" }).firestore();
  const outsiderDb = testEnv.authenticatedContext("outsider", { email: "outsider@example.com" }).firestore();

  // Member creates comment
  await assertSucceeds(
    setDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1/comments/cm_1"), {
      authorUid: "member",
      authorName: "Member",
      text: "Great track!",
      createdAt: serverTimestamp(),
    }),
  );
  // Cannot spoof comment author or update existing comment
  await assertFails(
    setDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1/comments/cm_spoof"), {
      authorUid: "owner",
      authorName: "Owner",
      text: "Fake",
      createdAt: serverTimestamp(),
    }),
  );
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/items/it_1/comments/cm_1"), {
      text: "Edited",
    }),
  );
  // Outsider cannot read comment
  await assertFails(getDoc(doc(outsiderDb, "collab_playlists/pl_1/items/it_1/comments/cm_1")));
  // Owner can moderate/delete comment
  await assertSucceeds(deleteDoc(doc(ownerDb, "collab_playlists/pl_1/items/it_1/comments/cm_1")));

  // Append-only activity feed
  await assertSucceeds(
    setDoc(doc(memberDb, "collab_playlists/pl_1/activity/ac_1"), {
      actorUid: "member",
      actorName: "Member",
      action: "added_song",
      summary: "Member added Song One",
      createdAt: serverTimestamp(),
    }),
  );
  await assertFails(
    updateDoc(doc(memberDb, "collab_playlists/pl_1/activity/ac_1"), {
      summary: "Tampered",
    }),
  );
  await assertFails(deleteDoc(doc(ownerDb, "collab_playlists/pl_1/activity/ac_1")));
});

test("expired invite fails and single-use invite can only be consumed once", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, "collab_playlist_invites/EXPIRED1"), {
      code: "EXPIRED1",
      playlistId: "pl_1",
      playlistTitle: "Road Trip",
      ownerId: "owner",
      active: true,
      expiresAt: pastTs(1),
      createdAt: pastTs(5),
      updatedAt: pastTs(5),
    });
    await setDoc(doc(db, "collab_playlist_invites/ONETIME1"), {
      code: "ONETIME1",
      playlistId: "pl_1",
      playlistTitle: "Road Trip",
      ownerId: "owner",
      active: true,
      singleUse: true,
      expiresAt: futureTs(2),
      createdAt: pastTs(1),
      updatedAt: pastTs(1),
    });
    await setDoc(doc(db, "collab_playlists/pl_onetime"), {
      id: "pl_onetime",
      title: "VIP",
      ownerId: "owner",
      ownerName: "Owner",
      memberIds: ["owner"],
      memberNames: { owner: "Owner" },
      inviteCode: "ONETIME1",
      inviteEnabled: true,
      createdAt: pastTs(1),
      updatedAt: pastTs(1),
    });
    await setDoc(doc(db, "collab_playlist_invites/ONETIME1"), {
      code: "ONETIME1",
      playlistId: "pl_onetime",
      playlistTitle: "VIP",
      ownerId: "owner",
      active: true,
      singleUse: true,
      expiresAt: futureTs(2),
      createdAt: pastTs(1),
      updatedAt: pastTs(1),
    });
  });

  const outsiderDb = testEnv.authenticatedContext("outsider", { email: "outsider@example.com" }).firestore();
  // Expired invite cannot be used to join
  await assertFails(
    updateDoc(doc(outsiderDb, "collab_playlists/pl_1"), {
      memberIds: arrayUnion("outsider"),
      "memberNames.outsider": "Outsider",
      lastJoinCode: "EXPIRED1",
      updatedAt: serverTimestamp(),
    }),
  );

  // Active outsider consumes single-use invite
  await assertSucceeds(
    updateDoc(doc(outsiderDb, "collab_playlist_invites/ONETIME1"), {
      active: false,
      usedByUid: "outsider",
      usedAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    }),
  );
  // Consuming again fails
  await assertFails(
    updateDoc(doc(outsiderDb, "collab_playlist_invites/ONETIME1"), {
      active: false,
      usedByUid: "outsider",
      usedAt: serverTimestamp(),
      updatedAt: serverTimestamp(),
    }),
  );
});
