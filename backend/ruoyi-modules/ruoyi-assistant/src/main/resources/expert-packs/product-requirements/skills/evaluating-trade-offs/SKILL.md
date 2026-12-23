---
name: evaluating-trade-offs
description: "用结构化框架比较方案取舍，写清代价与前提"
version: "1.0.0"
displayName: 评估取舍
minRole: member
license: MIT
---
# Evaluating Trade-Offs

Master the art of weighing competing options to maximize long-term impact and team velocity.

Help the user with evaluating trade-offs using insights from 14 guests and posts across Lenny's Podcast and Newsletter.

## How to Help

1. **Framework Selection** - Match the right decision template to the specific tradeoff scenario you are facing.
2. **ROI Calculation** - Assist in modeling the long-term business impact versus the operational costs of a proposed path.
3. **Stakeholder Communication** - Refine how you present tradeoffs to leadership to ensure they see the hidden costs of saying yes.
4. **Bias Detection** - Identify common traps like the sunk cost fallacy or the just one more engineer myth in your current thinking.

## Core Principles

### Surface rabbit holes during shaping
Ryan Singer: "I often use this analogy of if you're doing a home renovation, you can have the most beautiful rendering of the new bedroom and we're going to have these lamps on the side of the bed that are coming out from the wall. But if you haven't checked if there's electricity in that wall there or not, it's going to drastically change the cost and the time and everything."

Involve senior engineers early to identify technical complexities and infrastructure constraints before committing the team to a high-fidelity design.

### Quantify the risk of inaction
From "This Week #13: Balancing outcome-thinking with design and technical requirements ⚖️": "To answer your question about how we balanced this outcome-thinking with engineering and design needs (which often don’t directly drive that outcome), it’s simple — extend your outcome thinking further out into the future. How much would this work benefit your outcome (e.g. growth, quality, retention) 1+ years out? What happens if you don’t do it? What are the chances of it being successful?"

Evaluate major technical or design investments by comparing the impact of doing the work now versus the cost and risk of doing nothing.

### Use SaaS for foundational needs
Austin Hay: "That's how you actually have a lot of velocity is thinking about not just build versus buy. It's build and buy now. So, you buy the tool to get 90% of the way there and then you build the cool thing on top with the other 10%. And so that architecting decision usually falls on this person."

Avoid reinventing the wheel by buying third-party solutions for core functionality and focusing internal engineering on proprietary layers.

## Templates & Frameworks

- **Five Techniques for Communicating Tradeoffs** (How to communicate tradeoffs so leaders will listen) - Tara Seshan's five-part playbook for making tradeoffs crystal clear to senior leaders, preventing the 'do both' default.
- **Magic Lenses (4 Classic Lenses + Custom)** (Introducing the Foundation Sprint: From the creators of the Design Sprint) - A technique for evaluating multiple product approaches by plotting them on multiple 2x2 charts, each representing a different decision-making perspective
- **Technical/Design Investment Evaluation Framework** (This Week #13: Balancing outcome-thinking with design and technical requirements ⚖️) - A scenario-based evaluation framework used at Airbnb to decide whether to invest in large technical or design work that doesn't directly drive near-term outcome
- **Build AND Buy** (Austin Hay) - A decision-making framework that replaces the binary 'Build vs. Buy' debate with a hybrid approach to software procurement.
- **Traffic Light Decision Matrix** (Naomi Gleit) - A visual table used in meetings to evaluate three options against specific criteria using color coding instead of a flat pros/cons list.
- **Weighted Decision-Making Spreadsheet** (Nicole Forsgren) - A spreadsheet to evaluate options based on weighted criteria.
- **The 'Optimizing For' Framework** (Nikita Miller) - A mental model for prioritization and trade-offs.
- **SCQA Tradeoff Decision Document** (How to communicate tradeoffs so leaders will listen) - A structured document for presenting a prioritization tradeoff to leadership, using the Situation-Complication-Question-Answer framework with a bottom-line-up-f
- **Should We Do This Ourselves? Document** (Jeff Weinstein) - An annual strategic document evaluating whether to build internal capabilities or use third-party vendors.
- **Build/Buy/Partner decision framework for large companies** (Tanguy Crusson) - How Atlassian evaluates whether to build internally, acquire, or partner when entering a new market

See `references/artifacts.md` for the full list with details.

## Questions to Help Users

- "What is the single clarifying question that helps the team filter priorities and resolve this specific tradeoff?"
- "If we choose to build this internally, what are the predicted long-term maintenance and operational costs?"
- "How does this project impact the broader company roadmap compared to our team's specific goals?"
- "What infrastructure constraints or technical rabbit holes might we encounter once development begins?"
- "Are we optimizing for a short-term metric or building a foundation for massive long-term customer value?"
- "Under what specific conditions would the alternative decision be superior to the one we are leaning toward?"

## Common Mistakes to Flag

- **The binary build-vs-buy trap** - Teams often assume they must either build a total custom solution or buy a rigid tool when a hybrid approach is usually more efficient.
- **Ignoring the cost of heroics** - Leaders often overlook how short-term pushes to do both options degrade team morale and operational stability over time.
- **Overestimating radical redesign success** - Radical changes are statistically more likely to fail than incremental improvements yet they are often chosen for their perceived simplicity.
- **The Just One More Engineer fallacy** - Believing that a single additional resource can fix a fundamentally flawed project structure or competitive disadvantage.

## Deep Dive

For all 13 sourced insights from 14 guests, see `references/guest-insights.md`

## Related Skills

- Roadmap Prioritization
- Goal Setting Okrs
- Planning Cadence
- High Stakes Decisions
