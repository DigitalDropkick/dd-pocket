# DD Pocket goals

DD Pocket is Digital Dropkick's private defensive instrument for a home that is also a working MSP office. Its purpose is to help Addam decide when to pause sensitive work and investigate. Reliability, evidence quality and recovery take priority over dashboard polish.

## What would justify a finding?

| Finding | Evidence needed | What the operator can do with it |
| --- | --- | --- |
| **Seen nearby** | A time-bounded Wi-Fi beacon or Bluetooth LE advertisement observed by the OnePlus. Include the collection outcome, coverage, sample count and any gaps. | Compare with a reviewed survey from the same site. Recheck an unfamiliar observation under comparable conditions. |
| **Connected to my network** | A matching, time-aligned association or authenticated session on owned network infrastructure. A DHCP lease can help corroborate the event, but can outlast a connection. | Check the network segment, expected equipment and authorized use. The phone's reception alone cannot establish membership. |
| **Accessed a system I control without my knowledge or outside scope** | A record from the affected system or service showing a successful session or action, the account or device involved, and the time. Compare it with the authorized work and confirm unexplained activity with the owner. | Pause the affected work and investigate an unexplained successful access. Record what is confirmed and what still needs attribution. |

The current collectors supply the first kind of evidence. The other two require separately authorized infrastructure or system records. A familiar radio address, signal strength or vendor label cannot establish who used a system.

## How the tool should support a decision

- Show whether collection completed and which frequencies had usable observations. An interrupted scan or an empty reference deserves a visible **insufficient coverage** result.
- Identify what changed, how often it was seen, and the independent check that could resolve it. A repeated unexplained change can warrant a targeted recheck before the next sensitive task. Addam owns the decision to pause or escalate.
- Keep approval of site baselines and equipment labels explicit. Preserve the original surveys and frozen references when evaluating a change.
- Collect only authorized observations. Work with broadcast announcements and scoped metadata. Keep communication contents, private identifiers, captures, inventories, credentials and signing material out of the shared repository. Limit shared validation records to versions, methods, aggregates and outcomes.

## Continuity

Start from the dated branch and test record before extending a feature. Record a new result with its commit, test environment and limits so the next engineer can tell what still needs the handset. [Implementation and evidence](STATUS.md) · [Next work and acceptance criteria](PLANS.md) · [Device and access boundaries](DEVICE.md)
