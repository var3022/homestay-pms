"use client";

import { useEffect, useState, type FormEvent } from "react";
const styles = {"section":"lv-guest-section","top":"lv-guest-top","kicker":"lv-guest-kicker","faqHeader":"lv-guest-faqHeader","feedbackIntro":"lv-guest-feedbackIntro","reviewGrid":"lv-guest-reviewGrid","reviewCard":"lv-guest-reviewCard","source":"lv-guest-source","reviewBottom":"lv-guest-reviewBottom","emptyState":"lv-guest-emptyState","platforms":"lv-guest-platforms","feedbackWrap":"lv-guest-feedbackWrap","googleButton":"lv-guest-googleButton","mini":"lv-guest-mini","form":"lv-guest-form","stars":"lv-guest-stars","starActive":"lv-guest-starActive","submit":"lv-guest-submit","faq":"lv-guest-faq","questions":"lv-guest-questions","question":"lv-guest-question","number":"lv-guest-number","plus":"lv-guest-plus","faqFooter":"lv-guest-faqFooter"};

const questions = [
  { question: "How do I check availability or reserve a room?", answer: "Send your dates, preferred room category and guest count through our enquiry form, WhatsApp or phone. We will confirm availability and the final rate before a reservation is confirmed." },
  { question: "What time are check-in and check-out?", answer: "Please confirm your arrival time with our team. Check-out is due by 12:00 noon IST unless an alternative is agreed in advance." },
  { question: "Are air conditioning and breakfast included?", answer: "We offer different packages with or without air conditioning and breakfast. Please check the selected package and the final confirmation before paying." },
  { question: "Can an additional guest stay in my room?", answer: "Extra guests are subject to each room category's occupancy limit and an additional per-person charge. Contact us with your total guest count for an accurate quote." },
  { question: "Is parking available?", answer: "Secure compound parking is available, subject to space. Please let us know in advance if you are arriving by car." },
  { question: "What is the cancellation or refund policy?", answer: "Cancellation and refund terms depend on your booking source and the terms given at confirmation. For bookings made on an OTA, check the policy shown on that platform." },
];

type Review = { source: "Google" | "Airbnb" | "Agoda"; name: string; quote: string; url: string; date?: string; rating?: number; authorUrl?: string; authorPhoto?: string; excerpt?: boolean; individualReviewUrlVerified?: boolean };

// Keep this empty until each testimonial is checked against its original review.
// Never invent guest names, ratings, review text, or aggregate scores.
const verifiedReviews: Review[] = [];
// Airbnb and Agoda review cards require an approved source and original attribution.
// The actual Google review records are loaded from our server-side Places API route.

const googleReviewUrl = process.env.NEXT_PUBLIC_LAVIVANTE_GOOGLE_REVIEW_URL || "https://maps.app.goo.gl/KHoYzKiHLuHw8ZR77";
const googleProfileUrl = process.env.NEXT_PUBLIC_LAVIVANTE_GOOGLE_PROFILE_URL || "https://maps.app.goo.gl/KHoYzKiHLuHw8ZR77";
const airbnbListingUrl = process.env.NEXT_PUBLIC_LAVIVANTE_AIRBNB_LISTING_URL || "https://www.airbnb.co.in/rooms/1826804939707145123";
const agodaListingUrl = process.env.NEXT_PUBLIC_LAVIVANTE_AGODA_LISTING_URL || "https://www.agoda.com/la-vivante-homestay-pg/hotel/coimbatore-in.html";
const airbnbRoomIds = ["1826804939707145123", "1826973442244668018", "1815250319938279923", "1826846827173736388", "1826835391864336497", "1826984319373612779"];

export default function GuestVoices() {
  const [name, setName] = useState("");
  const [rating, setRating] = useState(0);
  const [message, setMessage] = useState("");
  const [experience, setExperience] = useState("Stay");
  const [googleReviews, setGoogleReviews] = useState<Review[]>([]);
  const [googleConfigured, setGoogleConfigured] = useState(false);
  const [reviewLoading, setReviewLoading] = useState(true);
  const reviews = [...googleReviews, ...verifiedReviews];
  useEffect(() => {
    const controller = new AbortController();
    fetch("/api/public/guest-reviews", { cache: "no-store", signal: controller.signal })
      .then((res) => res.json())
      .then((data: { configured?: boolean; reviews?: Review[] }) => {
        if (!controller.signal.aborted) {
          setGoogleConfigured(Boolean(data.configured));
          setGoogleReviews(Array.isArray(data.reviews) ? data.reviews : []);
        }
      })
      .catch(() => {})
      .finally(() => { if (!controller.signal.aborted) setReviewLoading(false); });
    return () => controller.abort();
  }, []);
  function sendFeedback(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (name.trim().length < 2 || message.trim().length < 10 || rating < 1) return;
    // Preview implementation: clearly hands off to the guest's email application;
    // no unverified claim of server-side delivery or public posting.
    const subject = "La Vivante guest feedback";
    const body = [
      "Guest name: " + name.trim(),
      "Experience: " + experience,
      "Rating: " + rating + " / 5",
      "",
      message.trim(),
    ].join("\n");
    window.location.href = "mailto:stay@lavivantegroups.com?subject=" + encodeURIComponent(subject) + "&body=" + encodeURIComponent(body);
  }

  return (
    <>
      <section className={styles.section} id="reviews" aria-labelledby="voices-title">
        <div className={styles.top}>
          <p className={styles.kicker}>THE PEOPLE WHO STAY</p>
          <h2 id="voices-title">Words from our <em>guests.</em></h2>
          <p>Genuine guest experiences, shared in their own words.</p>
        </div>
        {reviews.length > 0 ? (
          <div className="lv-marquee" aria-label="Guest review carousel">
            <div className="lv-marquee-edge lv-marquee-left" aria-hidden="true" />
            <div className={"lv-marquee-track" + (reviews.length === 1 ? " lv-marquee-single" : "")}>
              {[0, 1].map((copy) => (
                <div className="lv-marquee-set" key={copy} aria-hidden={copy === 1 ? "true" : undefined}>
                  {reviews.map((review, index) => (
                    <article className={"lv-marquee-card" + (review.individualReviewUrlVerified ? " lv-marquee-clickable" : "")} key={review.source + review.url + index}>
                      {review.individualReviewUrlVerified && <a className="lv-marquee-card-hitbox" href={review.url} target="_blank" rel="noopener noreferrer" tabIndex={copy === 0 ? 0 : -1} aria-label={"Read " + review.name + "\u0027s original Google review"} /> }
                      <div className="lv-marquee-card-top">
                        <span className={styles.source}>{review.source}</span>
                        <span className="lv-marquee-stars" aria-label={copy === 0 ? (review.rating || 0) + " out of 5 stars" : undefined}>
                          {review.rating ? "★".repeat(Math.max(0, Math.min(5, Math.round(review.rating)))) : ""}
                        </span>
                      </div>
                      {review.quote ? <blockquote>“{review.quote}{review.excerpt ? "…" : ""}”</blockquote> : <p className="lv-marquee-rating-only">Rated {review.rating} out of 5 stars</p>}
                      <div className="lv-marquee-card-footer">
                        <div className="lv-marquee-guest">
                          {review.authorPhoto ? <img src={review.authorPhoto} width={38} height={38} alt="" referrerPolicy="no-referrer" /> : null}
                          <div><strong>{review.name}</strong>{review.date ? <span>{review.date}</span> : null}</div>
                        </div>
                        <span>Google review</span>
                      </div>
                    </article>
                  ))}
                </div>
              ))}
            </div>
            <div className="lv-marquee-edge lv-marquee-right" aria-hidden="true" />
          </div>
        ) : (
          <div className={styles.emptyState}>{reviewLoading ? "Loading guest reviews…" : googleConfigured ? "Verified guest reviews have not been added yet." : "Verified guest reviews have not been added yet."}</div>
        )}
        <div className={styles.feedbackWrap} id="feedback">
          <div className={styles.feedbackIntro}>
            <p className={styles.kicker}>TELL US ABOUT YOUR STAY</p>
            <h3>Your voice makes us <em>better.</em></h3>
            <p>Share a compliment, suggestion or concern directly with La Vivante. Your message opens in your email app for you to review and send; it will not be posted publicly.</p>
            {googleReviewUrl && <a className={styles.googleButton} href={googleReviewUrl} target="_blank" rel="noopener noreferrer">Prefer to review us on Google? <span aria-hidden="true">↗</span></a>}
            <p className={styles.mini}>Google reviews are submitted on Google, not through this form.</p>
          </div>
          <form className={styles.form} onSubmit={sendFeedback}>
            <label htmlFor="voice-name">Your name</label>
            <input id="voice-name" value={name} maxLength={80} onChange={(event) => setName(event.target.value)} placeholder="Your name" autoComplete="name" minLength={2} required />
            <label htmlFor="voice-topic">Your experience</label>
            <select id="voice-topic" value={experience} onChange={(event) => setExperience(event.target.value)}>
              <option>Stay</option><option>Booking experience</option><option>Service</option><option>Suggestion</option><option>Other</option>
            </select>
            <fieldset className={styles.stars}>
              <legend>How was your experience?</legend>
              {[1, 2, 3, 4, 5].map((star) => <button key={star} type="button" aria-label={star + " stars"} aria-pressed={rating === star} onClick={() => setRating(star)} className={star <= rating ? styles.starActive : ""}>★</button>)}
            </fieldset>
            <label htmlFor="voice-message">Your feedback</label>
            <textarea id="voice-message" rows={4} value={message} minLength={10} maxLength={2000} required onChange={(event) => setMessage(event.target.value)} placeholder="Tell us about your experience..." />
            <button className={styles.submit} type="submit" disabled={rating < 1 || name.trim().length < 2 || message.trim().length < 10}>Continue to email <span aria-hidden="true">↗</span></button>
            <p className={styles.mini}>No message is sent until you send it from your email app.</p>
          </form>
        </div>
      </section>
      <section className={styles.faq} id="faq" aria-labelledby="faq-title">
        <div className={styles.faqHeader}><p className={styles.kicker}>GOOD TO KNOW</p><h2 id="faq-title">Frequently asked <em>questions.</em></h2><p>A few details to help you plan a comfortable stay.</p></div>
        <div className={styles.questions}>{questions.map((item, index) => <details key={item.question} className={styles.question}><summary><span className={styles.number}>{String(index + 1).padStart(2, "0")}</span>{item.question}<span className={styles.plus} aria-hidden="true">+</span></summary><p>{item.answer}</p></details>)}</div>
        <p className={styles.faqFooter}>Still have a question? <a href="#contact">Talk to our team ↗</a></p>
      </section>
    </>
  );
}
