/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package services

import connectors.RegistrationConnector
import logging.Logging
import models.domain.VatCustomerInfo
import models.responses.ErrorResponse
import models.{SavedPendingRegistration, SavedPendingRegistrationWithUserAnswers, UserAnswers}
import uk.gov.hmrc.http.HeaderCarrier
import utils.FutureSyntax.FutureOps

import javax.inject.Inject
import scala.concurrent.{ExecutionContext, Future}

class PendingRegistrationService @Inject()(
                                            registrationConnector: RegistrationConnector
                                          )(implicit ec: ExecutionContext) extends Logging {


  def getPendingRegistration(
                              intermediaryNumber: String
                            )(implicit hc: HeaderCarrier): Future[Seq[SavedPendingRegistrationWithUserAnswers]] = {

    registrationConnector.getPendingRegistrations(intermediaryNumber).flatMap {
      case Right(pendingRegistration) =>
        toSavedPendingRegistrationWithUserAnswers(pendingRegistration)
      case Left(errorResponse) =>
        val message: String = s"Unable to retrieve pending registrations for intermediary " +
          s"number [$intermediaryNumber]: $errorResponse"
        logger.error(message)
        throw new Exception(message)
    }
  }

  private def toSavedPendingRegistrationWithUserAnswers(
                                                         savedPendingRegistration: Seq[SavedPendingRegistration]
                                                       )(implicit hc: HeaderCarrier): Future[Seq[SavedPendingRegistrationWithUserAnswers]] = {

    Future.sequence(savedPendingRegistration.map { savedPendingRegistration =>

      val maybeClientHasVatNumber = (savedPendingRegistration.userAnswersData \ "clientHasVatNumber").asOpt[Boolean]
      val maybeClientBasedInUK = (savedPendingRegistration.userAnswersData \ "businessBasedInUK").asOpt[Boolean]

      val maybeUKVAT = (maybeClientHasVatNumber, maybeClientBasedInUK) match {
        case (Some(true), Some(true)) => (savedPendingRegistration.userAnswersData \ "clientVatNumber").asOpt[String]
        case _ => None
      }

      val futureMaybeVatInfo: Future[Either[ErrorResponse, Option[VatCustomerInfo]]] = maybeUKVAT match {
        case Some(ukVatNumber) =>
          registrationConnector.getVatCustomerInfo(ukVatNumber).map {
            case Right(vatInfo) => Right(Some(vatInfo))
            case Left(error) => Left(error)
          }
        case _ => Right(None).toFuture
      }

      futureMaybeVatInfo.map {
        case Right(maybeVatInfo) =>
          val userAnswers = UserAnswers(
            "",
            savedPendingRegistration.journeyId,
            savedPendingRegistration.userAnswersData,
            maybeVatInfo
          )

          SavedPendingRegistrationWithUserAnswers(
            savedPendingRegistration.journeyId,
            savedPendingRegistration.uniqueUrlCode,
            userAnswers.copy(vatInfo = maybeVatInfo),
            savedPendingRegistration.lastUpdated,
            savedPendingRegistration.uniqueActivationCode,
            savedPendingRegistration.intermediaryDetails
          )
        case Left(error) => throw new Exception(s"Error when getting VAT info for NETP $maybeUKVAT")
      }
    })
  }

}
