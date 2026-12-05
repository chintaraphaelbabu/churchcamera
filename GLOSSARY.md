# StreamCam Pro

StreamCam Pro turns an Android phone into a remotely controlled camera and lets its operator join a room for intercom audio.

## Camera and operator

**Camera-only mode**:
Using the phone as a camera without joining an intercom room.
_Avoid_: Offline mode

**Camera slot**:
The numbered position an operator claims in an intercom room to identify their camera. It is separate from the phone's physical lens selection.
_Avoid_: Camera number, lens number

**Operator**:
A person using StreamCam Pro to provide a camera feed and optionally join room intercom.
_Avoid_: Participant (when referring specifically to the camera-app user)

## Intercom

**Control server**:
The laptop-hosted service that provides joinable rooms and coordinates operator sessions.
_Avoid_: Relay (the OBS tally relay is a separate service)

**Intercom room**:
A server-managed group that an operator joins to communicate with other participants.
_Avoid_: Channel

**Server QR code**:
A QR code displayed by the laptop that contains the control server's address, allowing an operator to connect when automatic discovery fails.
_Avoid_: Room QR code, invite QR

**Session**:
An operator's in-memory connection to a control server and, when joined, an intercom room. Session details are not carried over to a later app launch.
_Avoid_: Account
