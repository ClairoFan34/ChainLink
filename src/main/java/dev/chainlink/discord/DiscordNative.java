package dev.chainlink.discord;

import com.sun.jna.Callback;
import com.sun.jna.IntegerType;
import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;

/**
 * JNA view of the parts of Discord Social SDK's C API (cdiscord.h) that Chain Link uses.
 *
 * <p>Conventions, from cdiscord.h and Discord's own C++ wrapper:
 * <ul>
 *   <li>Every handle type ({@code Discord_Client}, {@code Discord_UserHandle}, ...) is a struct holding one
 *       pointer. We pass a {@link Pointer} to an 8-byte block (see {@link Handles}).</li>
 *   <li>C {@code bool} is 1 byte, so it is declared as {@code byte} here (JNA's boolean is 4 bytes).</li>
 *   <li>{@code uint64_t} is {@code long}; enums are {@code int}.</li>
 *   <li>Strings the SDK hands out (out-params and callback arguments) are ours to free with
 *       {@link #Discord_Free}. Strings we pass in are only borrowed for the call.</li>
 *   <li>Callbacks only fire inside {@link #Discord_RunCallbacks}, which we call on the client thread.</li>
 * </ul>
 */
@SuppressWarnings({"unused", "UnusedReturnValue"})
public interface DiscordNative extends Library {

    // ---- value types ----

    final class SizeT extends IntegerType {
        public SizeT() { this(0); }
        public SizeT(long value) { super(Native.SIZE_T_SIZE, value, true); }
    }

    @Structure.FieldOrder({"ptr", "size"})
    class DString extends Structure {
        public Pointer ptr;
        public SizeT size = new SizeT();

        public DString() {}

        public static class ByValue extends DString implements Structure.ByValue {}
    }

    /** {@code Discord_RelationshipHandleSpan}: array of one-pointer handle structs. */
    @Structure.FieldOrder({"ptr", "size"})
    class HandleSpan extends Structure {
        public Pointer ptr;
        public SizeT size = new SizeT();
    }

    // ---- enums ----

    int STATUS_DISCONNECTED = 0, STATUS_CONNECTING = 1, STATUS_CONNECTED = 2, STATUS_READY = 3,
            STATUS_RECONNECTING = 4, STATUS_DISCONNECTING = 5, STATUS_HTTP_WAIT = 6;
    int RELATIONSHIP_FRIEND = 1;
    int USER_STATUS_ONLINE = 0, USER_STATUS_OFFLINE = 1, USER_STATUS_IDLE = 3, USER_STATUS_DND = 4,
            USER_STATUS_INVISIBLE = 5, USER_STATUS_STREAMING = 6;
    int LOG_WARNING = 3, LOG_ERROR = 4;
    int TOKEN_TYPE_BEARER = 1;

    // ---- callbacks ----

    interface FreeFn extends Callback { void invoke(Pointer userData); }

    interface AuthorizationCallback extends Callback {
        void invoke(Pointer result, DString.ByValue code, DString.ByValue redirectUri, Pointer userData);
    }

    interface TokenExchangeCallback extends Callback {
        void invoke(Pointer result, DString.ByValue accessToken, DString.ByValue refreshToken, int tokenType,
                    int expiresIn, DString.ByValue scopes, Pointer userData);
    }

    interface UpdateTokenCallback extends Callback { void invoke(Pointer result, Pointer userData); }

    interface LogCallback extends Callback { void invoke(DString.ByValue message, int severity, Pointer userData); }

    interface StatusChangedCallback extends Callback {
        void invoke(int status, int error, int errorDetail, Pointer userData);
    }

    interface ResultCallback extends Callback { void invoke(Pointer result, Pointer userData); }

    interface AcceptActivityInviteCallback extends Callback {
        void invoke(Pointer result, DString.ByValue joinSecret, Pointer userData);
    }

    interface ActivityInviteCallback extends Callback { void invoke(Pointer invite, Pointer userData); }

    interface ActivityJoinCallback extends Callback { void invoke(DString.ByValue joinSecret, Pointer userData); }

    int ACTIVITY_TYPE_PLAYING = 0;
    int PARTY_PRIVATE = 0;
    int PLATFORM_DESKTOP = 1;
    int INVITE_TYPE_JOIN = 1;

    // ---- global ----

    void Discord_Free(Pointer ptr);
    void Discord_RunCallbacks();

    // ---- Discord_Client ----

    void Discord_Client_Init(Pointer self);
    void Discord_Client_Drop(Pointer self);
    void Discord_Client_SetApplicationId(Pointer self, long applicationId);
    void Discord_Client_CreateAuthorizationCodeVerifier(Pointer self, Pointer returnValue);
    void Discord_Client_GetDefaultPresenceScopes(DString returnValue);
    void Discord_Client_Authorize(Pointer self, Pointer args, AuthorizationCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_GetToken(Pointer self, long applicationId, DString.ByValue code, DString.ByValue codeVerifier,
                                 DString.ByValue redirectUri, TokenExchangeCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_RefreshToken(Pointer self, long applicationId, DString.ByValue refreshToken,
                                     TokenExchangeCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_UpdateToken(Pointer self, int tokenType, DString.ByValue token, UpdateTokenCallback cb,
                                    FreeFn free, Pointer userData);
    void Discord_Client_Connect(Pointer self);
    void Discord_Client_Disconnect(Pointer self);
    void Discord_Client_SetStatusChangedCallback(Pointer self, StatusChangedCallback cb, FreeFn free, Pointer userData);
    int Discord_Client_GetStatus(Pointer self);
    void Discord_Client_StatusToString(int status, DString returnValue);
    void Discord_Client_ErrorToString(int error, DString returnValue);
    void Discord_Client_GetRelationships(Pointer self, HandleSpan returnValue);
    byte Discord_Client_GetCurrentUserV2(Pointer self, Pointer returnValue);
    void Discord_Client_AddLogCallback(Pointer self, LogCallback cb, FreeFn free, Pointer userData, int minSeverity);

    // ---- rich presence and invites ----

    void Discord_Client_UpdateRichPresence(Pointer self, Pointer activity, ResultCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_ClearRichPresence(Pointer self);
    void Discord_Client_SendActivityInvite(Pointer self, long userId, DString.ByValue content, ResultCallback cb,
                                           FreeFn free, Pointer userData);
    void Discord_Client_AcceptActivityInvite(Pointer self, Pointer invite, AcceptActivityInviteCallback cb,
                                             FreeFn free, Pointer userData);
    void Discord_Client_SetActivityInviteCreatedCallback(Pointer self, ActivityInviteCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_SetActivityInviteUpdatedCallback(Pointer self, ActivityInviteCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_SetActivityJoinCallback(Pointer self, ActivityJoinCallback cb, FreeFn free, Pointer userData);
    byte Discord_Client_GetUser(Pointer self, long userId, Pointer returnValue);

    void Discord_Activity_Init(Pointer self);
    void Discord_Activity_Drop(Pointer self);
    void Discord_Activity_SetType(Pointer self, int value);
    void Discord_Activity_SetState(Pointer self, DString value);
    byte Discord_Activity_State(Pointer self, DString returnValue);
    void Discord_Activity_SetDetails(Pointer self, DString value);
    byte Discord_Activity_Details(Pointer self, DString returnValue);
    void Discord_Activity_SetParty(Pointer self, Pointer value);
    byte Discord_Activity_Party(Pointer self, Pointer returnValue);
    void Discord_Activity_SetSecrets(Pointer self, Pointer value);
    void Discord_Activity_SetSupportedPlatforms(Pointer self, int value);

    void Discord_ActivityParty_Init(Pointer self);
    void Discord_ActivityParty_Drop(Pointer self);
    void Discord_ActivityParty_SetId(Pointer self, DString.ByValue value);
    void Discord_ActivityParty_Id(Pointer self, DString returnValue);
    void Discord_ActivityParty_SetCurrentSize(Pointer self, int value);
    int Discord_ActivityParty_CurrentSize(Pointer self);
    byte Discord_Client_RegisterLaunchCommand(Pointer self, long applicationId, DString.ByValue command);
    void Discord_ActivityParty_SetMaxSize(Pointer self, int value);
    void Discord_ActivityParty_SetPrivacy(Pointer self, int value);

    void Discord_ActivitySecrets_Init(Pointer self);
    void Discord_ActivitySecrets_Drop(Pointer self);
    void Discord_ActivitySecrets_SetJoin(Pointer self, DString.ByValue value);

    void Discord_ActivityInvite_Drop(Pointer self);
    long Discord_ActivityInvite_SenderId(Pointer self);
    int Discord_ActivityInvite_Type(Pointer self);
    long Discord_ActivityInvite_ApplicationId(Pointer self);
    void Discord_ActivityInvite_PartyId(Pointer self, DString returnValue);
    byte Discord_ActivityInvite_IsValid(Pointer self);

    byte Discord_UserHandle_GameActivity(Pointer self, Pointer returnValue);

    // ---- Chain Link friends ("game friends", stored by Discord per app) ----
    int RELATIONSHIP_PENDING_INCOMING = 3, RELATIONSHIP_PENDING_OUTGOING = 4;
    int Discord_RelationshipHandle_GameRelationshipType(Pointer self);
    void Discord_Client_SendGameFriendRequestById(Pointer self, long userId, ResultCallback cb, FreeFn free, Pointer userData);
    void Discord_Client_AcceptGameFriendRequest(Pointer self, long userId, ResultCallback cb, FreeFn free, Pointer userData);

    // ---- auth objects ----

    void Discord_AuthorizationCodeVerifier_Drop(Pointer self);
    void Discord_AuthorizationCodeVerifier_Challenge(Pointer self, Pointer returnValue);
    void Discord_AuthorizationCodeVerifier_Verifier(Pointer self, DString returnValue);
    void Discord_AuthorizationCodeChallenge_Drop(Pointer self);
    void Discord_AuthorizationArgs_Init(Pointer self);
    void Discord_AuthorizationArgs_Drop(Pointer self);
    void Discord_AuthorizationArgs_SetClientId(Pointer self, long value);
    void Discord_AuthorizationArgs_SetScopes(Pointer self, DString.ByValue value);
    void Discord_AuthorizationArgs_SetCodeChallenge(Pointer self, Pointer value);

    // ---- results ----

    void Discord_ClientResult_Drop(Pointer self);
    void Discord_ClientResult_Error(Pointer self, DString returnValue);
    byte Discord_ClientResult_Successful(Pointer self);
    int Discord_ClientResult_ErrorCode(Pointer self);
    int Discord_ClientResult_Type(Pointer self);
    /** HTTP status of a failed call to Discord, or 0. */
    int Discord_ClientResult_Status(Pointer self);
    byte Discord_ClientResult_Retryable(Pointer self);

    /** Discord_ErrorType: the player is offline, or the network got in the way. */
    int ERROR_TYPE_NETWORK = 1;

    /** Discord's "You are already friends with that user" (friends of the requested type). */
    int ERROR_ALREADY_FRIENDS = 80007;

    // ---- relationships and users ----

    void Discord_RelationshipHandle_Drop(Pointer self);
    int Discord_RelationshipHandle_DiscordRelationshipType(Pointer self);
    long Discord_RelationshipHandle_Id(Pointer self);
    byte Discord_RelationshipHandle_User(Pointer self, Pointer returnValue);
    void Discord_UserHandle_Drop(Pointer self);
    long Discord_UserHandle_Id(Pointer self);
    void Discord_UserHandle_Username(Pointer self, DString returnValue);
    void Discord_UserHandle_DisplayName(Pointer self, DString returnValue);
    int Discord_UserHandle_Status(Pointer self);
}
