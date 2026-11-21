// Sends the 6-digit sign-in code through your own SMTP server or mail provider.
import nodemailer from "nodemailer";

export interface Mailer { sendCode(to: string, code: string): Promise<void> }

export class SmtpMailer implements Mailer {
  private transport: nodemailer.Transporter;
  private from: string;
  constructor(smtpUrl: string, from: string) {
    this.transport = nodemailer.createTransport(smtpUrl);
    this.from = from;
  }

  async sendCode(to: string, code: string): Promise<void> {
    await this.transport.sendMail({
      from: this.from,
      to,
      subject: `${code} is your EngiLoop code`,
      text: `Your EngiLoop sign-in code is ${code}\n\nIt expires in 10 minutes. If you did not ask for it, you can ignore this email.\n`,
      html: `<p>Your EngiLoop sign-in code is</p><p style="font-size:28px;font-weight:bold;letter-spacing:4px">${code}</p>` +
        `<p>It expires in 10 minutes. If you did not ask for it, you can ignore this email.</p>`,
    });
  }

  verify(): Promise<true> { return this.transport.verify(); }
}

/** Development only: prints codes to the server log instead of emailing them. */
export class LogMailer implements Mailer {
  async sendCode(to: string, code: string): Promise<void> {
    console.log(`[dev] sign-in code for ${to}: ${code}`);
  }
}
