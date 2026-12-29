# 1. Give the lane up before anybody can see the code

**Situation.** Phone A hands a lane to phone E by showing a code. Neither has a network. A can never be sure that E has
read it: a receipt can be lost, and so can the answer to a receipt.

**Decision.** A writes down that it no longer has the lane, in the same transaction as the signed code, and only then
shows it. It never takes the lane back, whatever happens. Showing the same code again is always possible and harmless.

**Instead of**

- *Taking it back after a while.* E may have read the code and be admitting. Then both do. The tests run this design,
  and a ticket is admitted twice.
- *Waiting for the receipt before giving up.* Between E's import and the receipt both have the lane. If the receipt is
  lost, that lasts for good.
- *Asking a server.* There is none within reach. That is the whole point.

**Consequence.** Until E has read the code, nobody may admit the lane. Usually that is a moment. If E is lost before it has
read it, or A before anybody has, it is **for good**: the code was made for E alone, and A cannot take the lane back. People
have to be sent elsewhere. This is chosen on purpose. A lane that stops is visible at once, and a ticket that was admitted
twice is not.
