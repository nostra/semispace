---
name: spacedotdoc
description: Generate a Graphviz DOT diagram (and SVG) of how a Java codebase uses SemiSpace. Entry types are circles inside the space, classes are boxes, and coloured arrows show write, read, take and notify. Use when asked to diagram, visualise or document the use of SemiSpace, a tuple space, or the events and messages which pass through the space.
---

# spacedotdoc: SemiSpace usage → DOT

The drawing answers: what is put into the space, by whom, who gets it out, and how they are matched.

Requires Graphviz (`dot`). If it is missing, write the `.dot` file anyway, and say that it was not rendered.

## Options

| Option | Default             | Values                                                                   |
|--------|---------------------|--------------------------------------------------------------------------|
| scope  | whole project       | a module, package or entry type: draw only this and its direct neighbours |
| fields | on                  | off: only the type name inside each circle                               |
| calls  | on                  | off: leave out the classes which only reach the space through another class |
| tests  | off                 | on: include use in test code                                             |
| legend | off                 | on: explain the arrows in the drawing itself                             |
| output | `docs/semispace.dot` | any path. The SVG gets the same base name                                |

Take the options from the request. Do not ask about them.

## Find the usage

Read the code. Do not draw from names or documentation alone.

1. Search for `org.semispace` in source and build files. This gives the classes which touch the space, and the version.
2. In those classes, find each operation on a `SemiSpaceInterface`:

   | Call                                     | Meaning                                                    |
   |------------------------------------------|------------------------------------------------------------|
   | `write(entry, leaseMs)`                  | puts a copy into the space                                 |
   | `read(template, timeoutMs)`, `readIfExists(template)` | gets a copy, the entry stays                  |
   | `take(template, timeoutMs)`, `takeIfExists(template)` | gets the entry and removes it                 |
   | `notify(template, listener, leaseMs)`    | calls the listener about matching entries. The event has only an id, not the entry |

3. Find the **concrete entry type** of each operation. The parameter is often generic or a supertype (`T`, `Object`, an interface), so follow the callers until you have the classes. Each concrete class is an entry type of its own.
4. Find which **template fields** are set, by reading how the template is created.
5. Find the **leases** and timeouts. Resolve constants to a readable duration.
6. Follow the wrappers outwards. If a class hides the space behind its own methods, find who calls these methods and which handlers it calls. Stop at the class which gives the event its meaning, such as a poller, a window or a REST resource.

### Matching

An entry matches a template when it has exactly the same class, and is equal in every template property which is not null.

- Properties are **public fields** and public no-argument **`getX()`** methods.
- `isX()` methods, private fields and **record accessors** such as `name()` are not seen.
- A template without visible values matches every entry of its class.

So a field which is set in a template, but is not visible, does not restrict anything. Do not draw it as matched, and report it as a probable bug.

### Actors

Subclasses of `org.semispace.actor.Actor` use the space through an `ActorHub`. The only entry type is `ActorMessage`. Draw
it as one circle for each payload type, named after the payload, and leave out the hub:

| In the actor             | Draw                                                        |
|--------------------------|-------------------------------------------------------------|
| `getTakeTemplates()`     | `notify` and `take` for each template                       |
| `getReadTemplates()`     | `notify` and `read` for each template                       |
| `send(payload)`          | `write` of the payload type                                 |
| `send(actorId, payload)` | `write` of the payload type, with the label `write to actor` |
| `receive(message)`       | `notify` and `take own` of payloads sent to the actor with `send(actorId, …)` |

Before version 2.2.0, actors are registered with `register(space)`. Draw them in the same way, and leave out `ActorManifest`.

## Draw

### Nodes

1. **Entry type:** a circle in the space cluster, with the type name in bold and one field per line below.
   - Write a field in **bold** if it is set in at least one `read`, `take` or `notify` template, and is visible to matching.
   - Give the values of a small enum: `kind: STATUS | ALERTS`.
   - More than 7 fields: write the matched ones first, then the most telling ones, then `…`.
2. **Class:** a rounded box with the class name in bold. Below it, one to three short lines on what it does or how many there are (`one per endpoint`).
   - Draw one box per class, not per instance. Write the multiplicity in the box.
   - If a class has clearly different modes, such as factory methods for different entry types, draw one box per mode in a cluster named after the class.
3. **Outside party:** if an entry type is written but never read or taken, or the other way around, first search again. If the storage is shared between processes, the other party may be another program: draw a dashed grey box `other process?`. Otherwise draw nothing extra. Report it in both cases.

### Edges

Arrows follow the data. Colour gives the operation.

| Operation   | Colour              | Style  | Direction     | Label                                        |
|-------------|---------------------|--------|---------------|----------------------------------------------|
| write       | `#047857` (green)   | solid  | class → entry | `write`                                      |
| take        | `#1d4ed8` (blue)    | solid  | entry → class | `take`                                       |
| read        | `#0e7490` (teal)    | solid  | entry → class | `read`                                       |
| notify      | `#b45309` (amber)   | dashed | entry → class | `notify`                                     |
| method call | `#94a3b8` (grey)    | solid  | caller → callee | the method name                            |

- One edge per class, entry type and operation, also when there are several call sites.
- Add how it matches or waits when it tells something: `take any`, `take own`, `take (waits 5 s)`.
- `notify` is for available entries. Say so if the listener is for something else: `notify taken`, `notify expired`, `notify renewed`, `notify all`.
- Calls which do not pass through the space are always grey, so nobody mistakes them for space traffic.

### Clusters and colours

Order from left to right: producers, space, consumers. Put a class which both writes and takes on the side of its main role.

| Cluster                    | Cluster fill | Node fill | Border and label |
|----------------------------|--------------|-----------|------------------|
| Producers                  | `#ecfdf5`    | `#d1fae5` | `#047857`        |
| Broker or coordinator, normally without a cluster | – | `#fef3c7` | `#b45309`   |
| SemiSpace                  | `#eff6ff`    | `#dbeafe` | `#1d4ed8`        |
| Classes wrapping the space | `#f5f3ff`    | `#ede9fe` | `#6d28d9`        |
| Consumers                  | `#fff1f2`    | `#ffe4e6` | `#be123c`        |

- Name the clusters in the words of the codebase, for example `Publishers` and `Listeners`.
- Leave out clusters which would be empty.
- Write the entry lease in the space label if all entries share it: `SemiSpace (entry lease: 10 minutes)`. Otherwise write it in each circle.
- Several named spaces or storages: one space cluster for each.

### Layout

- An edge from right to left disturbs the ranks. Write it with the left node first, and add `dir=back`: `"Entry" -> "Consumer" [label="write", dir=back]`.
- Quote every node ID. Labels are HTML, so escape `&`, `<` and `>`.
- Keep a stable order, so that git diffs are small: clusters from left to right, nodes as they appear in the flow, edges grouped by operation.
- More than about 12 entry types: make one drawing per module or flow instead, and say how you split it.

## Template

```dot
// How <project> uses SemiSpace <version>. Created with spacedotdoc, may be edited by hand.
// Render: dot -Tsvg docs/semispace.dot -o docs/semispace.svg
// Options: scope=all fields=on calls=on tests=off legend=off
//
// Notation
//   circle       entry type in the space, with its fields. Bold field = used for matching
//   rounded box  class
//   green        write
//   blue         take (removes the entry)
//   teal         read (the entry stays)
//   amber dashed notify (only a wake-up, does not carry the entry)
//   grey         ordinary method call, not via the space
// Arrows follow the data.
//
// Sources: <the classes which touch the space>
digraph semispace {
	graph [rankdir=LR, nodesep=0.5, ranksep=1.3, fontname="Helvetica", fontsize=13,
		labelloc=t, label="SemiSpace in <project>"]
	node [shape=box, style="rounded,filled", fillcolor="#ffffff", color="#334155", penwidth=1.5,
		fontname="Helvetica", fontsize=12, margin="0.18,0.1"]

	subgraph cluster_producers {
		label="Producers"; style="rounded,filled"; fillcolor="#ecfdf5"; color="#047857"; fontcolor="#047857"
		node [fillcolor="#d1fae5", color="#047857"]
		"OrderResource" [label=<<B>OrderResource</B><BR/><FONT POINT-SIZE="9">REST endpoint</FONT>>]
		"OrderService" [label=<<B>OrderService</B>>]
	}

	subgraph cluster_space {
		label="SemiSpace"; style="rounded,filled"; fillcolor="#eff6ff"; color="#1d4ed8"; fontcolor="#1d4ed8"
		node [shape=circle, style=filled, margin="0.02", fillcolor="#dbeafe", color="#1d4ed8"]
		"Order" [label=<<B>Order</B><BR/><FONT POINT-SIZE="9"><B>state</B><BR/>orderId<BR/>lines<BR/><I>lease 1 hour</I></FONT>>]
		"Receipt" [label=<<B>Receipt</B><BR/><FONT POINT-SIZE="9"><B>orderId</B><BR/>total<BR/><I>lease 1 minute</I></FONT>>]
	}

	subgraph cluster_consumers {
		label="Consumers"; style="rounded,filled"; fillcolor="#fff1f2"; color="#be123c"; fontcolor="#be123c"
		node [fillcolor="#ffe4e6", color="#be123c"]
		"Dashboard" [label=<<B>Dashboard</B>>]
		"PackingWorker" [label=<<B>PackingWorker</B><BR/><FONT POINT-SIZE="9">4 threads</FONT>>]
	}

	// Method calls
	edge [fontname="Helvetica", fontsize=10, color="#94a3b8", fontcolor="#64748b", penwidth=1, style=solid]
	"OrderResource" -> "OrderService" [label="place"]

	// write
	edge [color="#047857", fontcolor="#047857", penwidth=1.6, style=solid]
	"OrderService" -> "Order" [label="write"]
	"Receipt" -> "PackingWorker" [label="write", dir=back]

	// take
	edge [color="#1d4ed8", fontcolor="#1d4ed8", penwidth=1.6, style=solid]
	"Order" -> "PackingWorker" [label="take"]
	"OrderService" -> "Receipt" [label="take (waits 5 s)", dir=back]

	// read
	edge [color="#0e7490", fontcolor="#0e7490", penwidth=1.6, style=solid]
	"Order" -> "Dashboard" [label="read"]

	// notify
	edge [color="#b45309", fontcolor="#b45309", penwidth=1.2, style=dashed]
	"Order" -> "PackingWorker" [label="notify"]
}
```

With `legend=on`, add this node after the clusters, with only the operations which are drawn:

```dot
	"__legend" [shape=note, style="", fontsize=9, color="#94a3b8",
		label=<<B>Legend</B><BR ALIGN="LEFT"/><FONT COLOR="#047857">write</FONT><BR ALIGN="LEFT"/><FONT COLOR="#1d4ed8">take: removes the entry</FONT><BR ALIGN="LEFT"/><FONT COLOR="#0e7490">read: the entry stays</FONT><BR ALIGN="LEFT"/><FONT COLOR="#b45309">notify: wake-up only</FONT><BR ALIGN="LEFT"/><FONT COLOR="#64748b">method call, not via the space</FONT><BR ALIGN="LEFT"/>bold field = used for matching<BR ALIGN="LEFT"/>>]
```

## Render and verify

```bash
dot -Tsvg docs/semispace.dot -o docs/semispace.svg
```

Also render a PNG to a temporary directory, look at it, and delete it afterwards. Check that:

- each operation found in the code has an edge, and each space edge has a call in the code
- each arrow points the way the data goes, also those with `dir=back`
- the bold fields are exactly those which are both set in a template and visible to matching
- no edge crosses a cluster title. If one does, move the title with `labeljust=r` or `labelloc=b`, or shorten it
- no labels overlap. If they do, increase `ranksep` or `nodesep`

## Update

The user may have edited the `.dot` file by hand, so an existing file is never regenerated from scratch.

1. Read the file, and take the options from its header. Options in the request override them.
2. Go through the code again, and compare it with the drawing.
3. Change only what differs. Keep wording, colours, grouping and order.
4. Render, verify, and report what was added, removed and changed.

If the file exists and was not made with this skill, ask before changing it, unless the user has named it.

## Reply

Keep it short:

- the files, and the flow in a few sentences
- what is simplified or left out
- anything suspicious: template fields invisible to matching, entry types which are never read or taken, templates which nobody writes entries for, and anything you could not determine from the code
