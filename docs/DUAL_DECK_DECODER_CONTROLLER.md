# Dual-deck decoder lifecycle controller

`DualDeckDecoderController` owns one decoder worker for Deck A and one for
Deck B. It enforces the critical replacement order:

1. Stop and join the old deck producer.
2. Wait for that deck's native queue flush acknowledgement (inside the worker).
3. Create and start the replacement worker.
4. Keep the other deck's worker untouched.

The controller supports independent load, play, pause, stop and stop-all
operations. A failed stop prevents replacement, avoiding two producers writing
to the same single-producer/single-consumer queue.

**Threading contract:** invoke its blocking lifecycle methods from an IO or
dedicated worker dispatcher, never from Compose's main thread or the Oboe
callback. This class establishes lifecycle ownership; Compose transport wiring
and device playback verification remain separate release gates.
