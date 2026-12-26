import { RunResult, ScenarioId } from './models';
import { scenarioById } from './scenarios';

/** An everyday version of a scenario, for visitors who have never heard of a quota. */
export interface Story {
  id: ScenarioId;
  name: string;
  question: string;
  problem: string;
  action: string;
  requestsLabel: string;
  unitsLabel: string;
  lesson: string;
  usedBy: string;
  /** Turns units into the thing the story counts, such as "2 seats". */
  amount: (units: number) => string;
}

/** In tour order. */
export const STORIES: readonly Story[] = [
  {
    id: 'QUOTA',
    name: 'Concert tickets',
    question: '30 seats and a rushing crowd. Will it oversell?',
    problem:
      'Tickets go on sale and everyone presses "Buy" at the same moment. A careless system checks for free seats, says yes to too many people, and sells seats that do not exist.',
    action: 'Open the doors',
    requestsLabel: 'How many people?',
    unitsLabel: 'Seats per person',
    lesson:
      'A limit is only useful if it holds when everyone arrives at once. MeterLatch checks and reserves in a single step, so two people can never take the same last seat.',
    usedBy: 'Monthly plan limits, stock in an online shop, event bookings.',
    amount: (units) => plural(units, 'seat'),
  },
  {
    id: 'IDEMPOTENCY',
    name: 'Paying twice',
    question: 'The page froze, so you tapped "Pay" again. Are you charged twice?',
    problem:
      'You pay, the screen hangs, and you tap again to be safe. The shop has to recognise that both taps are the same purchase. It must also notice if the second tap asks for a different amount.',
    action: 'Tap "Pay" twice',
    requestsLabel: 'Taps',
    unitsLabel: 'Price in dollars',
    lesson:
      'Connections drop all the time, and apps try again by themselves. MeterLatch remembers each purchase and hands back the original receipt instead of charging again.',
    usedBy: 'Card payments, money transfers, food orders.',
    amount: (units) => `$${units}`,
  },
  {
    id: 'RATE_LIMIT',
    name: 'The busy café',
    question: 'Everyone orders in the same second. Who gets served?',
    problem:
      'The counter can take 10 orders every 20 seconds. If it said yes to everybody, the kitchen would fall behind and nobody would get coffee.',
    action: 'Send in the crowd',
    requestsLabel: 'How many people?',
    unitsLabel: 'Coffees per person',
    lesson:
      'Slowing a sudden rush keeps the service working for everyone. People who are asked to wait pay nothing and are told when to come back.',
    usedBy: 'Login pages, public websites, AI tools.',
    amount: (units) => plural(units, 'coffee'),
  },
  {
    id: 'DELAYED',
    name: 'The lost parcel',
    question: 'You paid, but the parcel went quiet. Will anyone notice?',
    problem:
      'Your payment went through, but the parcel is stuck on the way. Many systems would never spot the gap. Here we hold one back on purpose so you can find it.',
    action: 'Send a parcel',
    requestsLabel: 'Parcels',
    unitsLabel: 'Items in the parcel',
    lesson:
      'Things do get lost between two systems. MeterLatch compares what was paid for with what arrived, so a missing item can be found and sent on.',
    usedBy: 'Deliveries, bank statements, monthly bills.',
    amount: (units) => plural(units, 'item'),
  },
  {
    id: 'NORMAL',
    name: 'Your phone plan',
    question: 'An ordinary day on a 100 GB plan. Does the meter add up?',
    problem:
      'Most days nothing goes wrong. You use some data, the meter moves, and you expect the bill to match exactly what you used.',
    action: 'Use some data',
    requestsLabel: 'How many times?',
    unitsLabel: 'GB each time',
    lesson:
      'You see the new balance straight away, and the bookkeeping catches up a moment later. Both must end on the same number.',
    usedBy: 'Phone data, electricity, cloud storage, AI credits.',
    amount: (units) => `${units} GB`,
  },
];

export function storyFor(id: ScenarioId): Story {
  const story = STORIES.find((candidate) => candidate.id === id);
  if (!story) {
    throw new Error(`Unknown story ${id}`);
  }
  return story;
}

export function isScenarioId(value: string | undefined): value is ScenarioId {
  return STORIES.some((story) => story.id === value);
}

/** Units this run added to the bill. Repeats are not new charges. */
export function chargedUnits(run: RunResult): number {
  return run.observations
    .filter((row) => row.code === 'ACCEPTED' && !row.replayed)
    .reduce((total, row) => total + row.units, 0);
}

/**
 * Tells the measured result in the story's words. Good news is only claimed when the numbers show
 * it. `chargedBefore` is what earlier runs in the same session already used.
 */
export function tellRun(run: RunResult, chargedBefore: number): string {
  const sentences = [
    ...TELLERS[run.scenario](run, chargedBefore + chargedUnits(run)),
    ...unexpected(run),
  ];
  return sentences.join(' ');
}

type Teller = (run: RunResult, chargedTotal: number) => string[];

const TELLERS: Record<ScenarioId, Teller> = {
  QUOTA: (run, total) => {
    const seats = scenarioById('QUOTA').quotaLimit;
    return [
      `${people(run.accepted)} got in.`,
      ...when(
        run.quotaRejected > 0,
        `${people(run.quotaRejected)} ${was(run.quotaRejected)} told there were not enough seats left.`,
      ),
      total <= seats
        ? `${total} of ${seats} seats are sold, and not one too many.`
        : `${total} seats were sold, but there are only ${seats}.`,
    ];
  },
  IDEMPOTENCY: (run) => [
    `You were charged $${chargedUnits(run)} in total.`,
    ...when(run.replayed > 0, 'The second tap got the same receipt back, with no new charge.'),
    ...when(run.conflicts > 0, 'The tap with a different amount was refused.'),
  ],
  RATE_LIMIT: (run) => [
    `${people(run.accepted)} ${was(run.accepted)} served.`,
    ...when(
      run.rateLimited > 0,
      `${people(run.rateLimited)} ${was(run.rateLimited)} asked to come back shortly, and paid nothing.`,
    ),
  ],
  DELAYED: (run) =>
    run.accepted > 0
      ? ['Your payment went through, and the parcel was held back on the way.']
      : ['The parcel was not accepted, so nothing was charged.'],
  NORMAL: (run, total) => {
    const limit = scenarioById('NORMAL').quotaLimit;
    return [
      `You used ${chargedUnits(run)} GB just now.`,
      `That makes ${total} of ${limit} GB, with ${limit - total} GB left.`,
    ];
  },
};

/** Outcomes that are not part of the story but still have to be reported. */
function unexpected(run: RunResult): string[] {
  const outOfQuota = run.scenario !== 'QUOTA' && run.quotaRejected > 0;
  const limited = run.scenario !== 'RATE_LIMIT' && run.rateLimited > 0;
  return [
    ...when(outOfQuota, `${tries(run.quotaRejected)} refused because the limit was reached.`),
    ...when(limited, `${tries(run.rateLimited)} refused for coming too quickly.`),
    ...when(run.failed > 0, `${tries(run.failed)} left without a clear answer.`),
    ...when(
      run.observations.length < run.requested,
      `Time ran out before all ${run.requested} could be sent.`,
    ),
  ];
}

function when(condition: boolean, sentence: string): string[] {
  return condition ? [sentence] : [];
}

function plural(value: number, word: string): string {
  return `${value} ${value === 1 ? word : `${word}s`}`;
}

function people(value: number): string {
  return value === 1 ? '1 person' : `${value} people`;
}

function was(value: number): string {
  return value === 1 ? 'was' : 'were';
}

function tries(value: number): string {
  return value === 1 ? '1 try was' : `${value} tries were`;
}
